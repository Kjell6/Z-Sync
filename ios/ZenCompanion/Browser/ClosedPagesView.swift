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

/// The archive's first screen: every page this phone closed, newest first and
/// grouped under the day it closed.
///
/// It is the archive sheet's root, so it builds no navigation stack of its
/// own and leaves the title to the sheet; the history is pushed on top of it.
struct ClosedPagesView: View {
    /// Opens a page as a new one, out of the list.
    var onOpen: (ClosedPage) -> Void

    @Environment(\.colorScheme) private var scheme

    private var store: ClosedPagesStore { .shared }

    /// Today, yesterday, and so on, each holding the pages closed that day.
    /// `entries` is newest first, so every day keeps that order.
    private var days: [(day: Date, pages: [ClosedPage])] {
        let calendar = Calendar.current
        let grouped = Dictionary(grouping: store.entries) {
            calendar.startOfDay(for: $0.closedAt)
        }
        return grouped.keys.sorted(by: >).map { ($0, grouped[$0] ?? []) }
    }

    var body: some View {
        content
            .background(Palette.groupedBackground(scheme).ignoresSafeArea())
    }

    @ViewBuilder
    private var content: some View {
        if store.entries.isEmpty {
            emptyState
        } else {
            // A List, not a stack of cards: the rows keep the card's shape and
            // the swipe to delete an entry stays inside it.
            List {
                Section { heading }
                ForEach(days, id: \.day) { group in
                    Section {
                        ForEach(group.pages) { page in
                            row(page)
                        }
                    } header: {
                        ArchiveDayHeader(day: group.day)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
        }
    }

    /// The screen's own heading, above the day headers. English, like the rest
    /// of the app. It scrolls away with the rows; the sheet's bar keeps "Archive".
    private var heading: some View {
        Text(verbatim: "Closed Tabs")
            .zenFont(22, weight: .semibold, design: .rounded)
            .foregroundStyle(Palette.ink(scheme))
            .accessibilityAddTraits(.isHeader)
            .listRowBackground(Color.clear)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets(top: 2, leading: 20, bottom: 2, trailing: 20))
    }

    private func row(_ page: ClosedPage) -> some View {
        SwipeToDeleteRow(
            scheme: scheme,
            onOpen: { onOpen(page) },
            onDelete: { store.remove(id: page.id) }
        ) {
            ClosedPageRow(page: page)
        }
        .listRowBackground(Palette.cell(scheme))
        .listRowSeparatorTint(Palette.separator(scheme))
    }

    private var emptyState: some View {
        VStack(spacing: 10) {
            Image(systemName: "archivebox")
                .font(.system(size: 30, weight: .medium))
                .foregroundStyle(Palette.ink(scheme).opacity(0.3))
            Text(verbatim: "No closed tabs")
                .zenFont(15, weight: .medium, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}
