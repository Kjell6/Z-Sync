import SwiftUI

/// The browsing history page of the archive: the pages opened in this
/// browser, newest first and grouped by day.
///
/// It is pushed inside the archive sheet's navigation stack, so it keeps no
/// stack and no Done of its own: the sheet owns both. The list and its rows
/// are the platform's inset-grouped ones, with the system's own swipe to
/// delete, so the screen scrolls, searches and deletes the way every other
/// iOS list does.
struct BrowserHistoryView: View {
    /// Opens the picked page; the archive sheet closes itself around the call.
    var onOpen: (BrowserVisit) -> Void

    @Environment(\.colorScheme) private var scheme
    @State private var query = ""

    private var store: BrowserHistoryStore { .shared }

    private var days: [(day: Date, visits: [BrowserVisit])] {
        let calendar = Calendar.current
        let grouped = Dictionary(grouping: store.search(query)) { calendar.startOfDay(for: $0.lastVisited) }
        return grouped.keys.sorted(by: >).map { ($0, grouped[$0] ?? []) }
    }

    var body: some View {
        content
            .background(Palette.groupedBackground(scheme).ignoresSafeArea())
            .navigationTitle(Text("history.title"))
            .navigationBarTitleDisplayMode(.inline)
            // Always, not automatic: inside the sheet the drawer otherwise
            // stayed hidden in portrait, leaving no way to search the history.
            .searchable(
                text: $query,
                placement: .navigationBarDrawer(displayMode: .always),
                prompt: Text("history.search")
            )
    }

    @ViewBuilder
    private var content: some View {
        if days.isEmpty {
            emptyState
        } else {
            List {
                ForEach(days, id: \.day) { group in
                    Section {
                        ForEach(group.visits) { visit in
                            row(visit)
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
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .scrollDismissesKeyboard(.immediately)
        }
    }

    private func row(_ visit: BrowserVisit) -> some View {
        Button {
            onOpen(visit)
        } label: {
            HStack(spacing: 12) {
                Favicon(urlString: visit.url, size: 26)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: visit.title.isEmpty ? visit.host : visit.title)
                        .zenFont(16, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                        .lineLimit(1)
                    Text(verbatim: secondaryText(visit))
                        .zenFont(12, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                        .lineLimit(1)
                }
                Spacer(minLength: 8)
            }
            .contentShape(Rectangle())
        }
        .accessibilityHint(Text(verbatim: visit.url))
        .swipeActions(edge: .trailing, allowsFullSwipe: true) {
            Button(role: .destructive) {
                store.remove(visit)
            } label: {
                Label("history.delete", systemImage: "trash")
            }
        }
    }

    private func secondaryText(_ visit: BrowserVisit) -> String {
        let time = visit.lastVisited.formatted(date: .omitted, time: .shortened)
        return "\(time) · \(visit.displayAddress)"
    }

    private var emptyState: some View {
        VStack(spacing: 10) {
            Image(systemName: query.isEmpty ? "clock" : "magnifyingglass")
                .font(.system(size: 30, weight: .medium))
                .foregroundStyle(Palette.ink(scheme).opacity(0.3))
            Text(query.isEmpty ? "history.empty" : "history.no_results")
                .zenFont(15, weight: .medium, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

/// The day above a group of history rows, read the way iOS reads a list of
/// days: "Today", "Yesterday", then the weekday for the past week, then the
/// date. Always written in English, like the rest of the app: the device's own
/// language was printing "Wednesday, 2. December 2026" — English names with a
/// German day ordinal.
enum HistoryDayHeader {
    /// The app is English-only, so its dates are too.
    private static let english = Locale(identifier: "en_US")
    private static let weekday = Date.FormatStyle(locale: english).weekday(.wide)
    private static let date = Date.FormatStyle(locale: english)
        .weekday(.wide).month(.wide).day().year()

    static func text(for day: Date, now: Date = Date(), calendar: Calendar = .current) -> String {
        let start = calendar.startOfDay(for: day)
        let today = calendar.startOfDay(for: now)
        if start == today { return String(localized: "history.today") }
        if let yesterday = calendar.date(byAdding: .day, value: -1, to: today), start == yesterday {
            return String(localized: "history.yesterday")
        }
        // The last week keeps its weekday; anything older needs the date.
        if let weekAgo = calendar.date(byAdding: .day, value: -6, to: today), start >= weekAgo {
            return day.formatted(weekday)
        }
        return day.formatted(date)
    }
}
