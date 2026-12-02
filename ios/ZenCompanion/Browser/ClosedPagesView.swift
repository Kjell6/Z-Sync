import SwiftUI

/// One page in the archive's "Recently closed": the history row's own shape,
/// with when it closed at the end and, for a page the browser let go of
/// itself, a word on why.
struct ClosedPageRow: View {
    let page: ClosedPage

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        HStack(spacing: 12) {
            Favicon(urlString: page.url, size: 26)
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: page.title ?? page.host)
                    .zenFont(15.5, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(1)
                Text(verbatim: secondaryText)
                    .zenFont(12, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Text(verbatim: page.closedAt.formatted(.relative(presentation: .named)))
                .zenFont(12, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                .lineLimit(1)
        }
        .padding(.vertical, 3)
        .contentShape(Rectangle())
        .accessibilityHint(Text(verbatim: page.url))
    }

    /// The site, and why it closed when the browser closed it.
    private var secondaryText: String {
        guard page.reason == .automatic else { return page.host }
        return "\(page.host) · \(String(localized: "archive.closed_automatically"))"
    }
}

/// Every page in "Recently closed", for the "Show all" row under the newest
/// few. It is pushed inside the archive sheet's own navigation stack, so it
/// carries no stack of its own.
struct ClosedPagesView: View {
    /// Opens a page as a new one, out of the list.
    var onOpen: (ClosedPage) -> Void

    @Environment(\.colorScheme) private var scheme
    @State private var confirmClear = false

    private var store: ClosedPagesStore { .shared }

    var body: some View {
        content
            .background(Palette.groupedBackground(scheme).ignoresSafeArea())
            .navigationTitle(Text("archive.recently_closed"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        confirmClear = true
                    } label: {
                        Text("archive.clear")
                    }
                    .disabled(store.entries.isEmpty)
                }
            }
            .confirmationDialog(
                Text("archive.clear_title"),
                isPresented: $confirmClear,
                titleVisibility: .visible
            ) {
                Button(role: .destructive) {
                    store.removeAll()
                } label: {
                    Text("archive.clear")
                }
                // The cancel role is dropped from the popup iOS 26 draws this
                // as, so the way back is a plain button.
                Button("common.cancel") {}
            } message: {
                Text("archive.clear_message")
            }
    }

    @ViewBuilder
    private var content: some View {
        if store.entries.isEmpty {
            VStack(spacing: 10) {
                Image(systemName: "archivebox")
                    .font(.system(size: 30, weight: .medium))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.3))
                Text("archive.empty")
                    .zenFont(15, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 32)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        } else {
            // A List, not a stack of cards: the swipe to delete an entry is the
            // system's own, and only a List has it.
            List {
                ForEach(store.entries) { page in
                    Button {
                        onOpen(page)
                    } label: {
                        ClosedPageRow(page: page)
                    }
                    .buttonStyle(PressedButtonStyle())
                    .listRowBackground(Palette.cell(scheme))
                    .listRowSeparatorTint(Palette.separator(scheme))
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        Button(role: .destructive) {
                            store.remove(id: page.id)
                        } label: {
                            Label {
                                Text("history.delete")
                            } icon: {
                                Image(systemName: "trash")
                            }
                        }
                    }
                }
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
        }
    }
}
