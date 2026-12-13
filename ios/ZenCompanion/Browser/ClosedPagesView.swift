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
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: page.title ?? page.host)
                    .zenFont(16, weight: .medium, design: .rounded)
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
        .contentShape(Rectangle())
        .accessibilityHint(Text(verbatim: page.url))
    }

    /// The site, and why it closed when the browser closed it.
    private var secondaryText: String {
        guard page.reason == .automatic else { return page.host }
        return "\(page.host) · \(String(localized: "archive.closed_automatically"))"
    }
}

/// The archive's first screen: when unused tabs are archived, then every page
/// this phone closed, newest first and grouped under the day it closed.
///
/// The lifetime row on top is the same choice as Settings → Tabs, so the page
/// says what it holds and where that comes from. It is the archive sheet's
/// root, so it builds no navigation stack of its own and leaves the title to
/// the sheet; the history is pushed on top of it. The rows are the platform's
/// own inset-grouped list rows, so the swipe to delete and the row spacing are
/// the system's, not this screen's.
struct ClosedPagesView: View {
    /// Opens a page as a new one, out of the list.
    var onOpen: (ClosedPage) -> Void
    var preferences: PreferencesStoring = AppServices.preferences

    @Environment(\.colorScheme) private var scheme
    @State private var lifetime: KeptPageLifetime?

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

    /// The stored lifetime, read when the sheet opens; a choice made here is
    /// written straight back, where the browser and Settings read it.
    private var lifetimeBinding: Binding<KeptPageLifetime> {
        Binding(
            get: { lifetime ?? KeptPageLifetime.stored(in: preferences) },
            set: { newValue in
                lifetime = newValue
                preferences.setString(newValue.rawValue, PreferenceKeys.keptPageLifetime, scope: .standard)
            }
        )
    }

    var body: some View {
        List {
            lifetimeSection
            if store.entries.isEmpty {
                emptyState
            } else {
                ForEach(days, id: \.day) { group in
                    Section {
                        ForEach(group.pages) { page in
                            row(page)
                        }
                    } header: {
                        // The platform's own section header, sized and
                        // upper-cased the way an inset-grouped list reads it.
                        Text(verbatim: HistoryDayHeader.text(for: group.day))
                            .font(.footnote)
                            .fontWeight(.semibold)
                            .textCase(.uppercase)
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .scrollContentBackground(.hidden)
        .background(Palette.groupedBackground(scheme).ignoresSafeArea())
    }

    /// When unused tabs close by themselves, and a sentence on what lands
    /// here: Settings' own card and note style, not a list row of its own.
    private var lifetimeSection: some View {
        Section {
            VStack(alignment: .leading, spacing: 8) {
                KeptPageLifetimeCard(lifetime: lifetimeBinding, scheme: scheme)
                Text(verbatim: lifetimeBinding.wrappedValue.archiveFooter)
                    .zenFont(12, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                    .fixedSize(horizontal: false, vertical: true)
                    // In line with the day headers below; the row's own
                    // rounded mask clips text set closer to its edge.
                    .padding(.horizontal, 16)
            }
            .listRowInsets(EdgeInsets())
            .listRowBackground(Color.clear)
            .listRowSeparator(.hidden)
        }
    }

    private func row(_ page: ClosedPage) -> some View {
        Button {
            onOpen(page)
        } label: {
            ClosedPageRow(page: page)
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            Button(role: .destructive) {
                store.remove(id: page.id)
            } label: {
                Label("history.delete", systemImage: "trash")
            }
        }
    }

    /// Below the lifetime row, so the choice stays in reach on an empty list.
    private var emptyState: some View {
        Section {
            VStack(spacing: 8) {
                Image(systemName: "archivebox")
                    .font(.system(size: 30, weight: .medium))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.3))
                Text("archive.empty_title")
                    .zenFont(15, weight: .semibold, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.75))
                Text("archive.empty_text")
                    .zenFont(13, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.5))
            }
            .multilineTextAlignment(.center)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 32)
            .listRowBackground(Color.clear)
        }
    }
}
