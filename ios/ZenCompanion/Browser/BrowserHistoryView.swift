import SwiftUI

/// The pages opened in this browser, newest first and grouped by day. One card
/// per day, app colours only, and the list's own swipe to delete an entry.
struct BrowserHistoryView: View {
    /// Opens the picked page: in the page behind the sheet, or in a new one
    /// when the overview came up without a page.
    var onOpen: (BrowserVisit) -> Void
    /// Opens a page from "Recently closed" as a new one; the archive sheet
    /// closes itself around the call.
    var onOpenClosed: (ClosedPage) -> Void = { _ in }
    /// Shown inside the archive sheet's own navigation stack: no stack of its
    /// own, no title and no Done, which the sheet keeps.
    var embedded = false

    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @State private var query = ""
    @State private var confirmClearClosed = false

    /// Closed pages stand above the history; the rest are a tap away.
    private static let closedShown = 5

    private var store: BrowserHistoryStore { .shared }
    private var closed: ClosedPagesStore { .shared }

    private var days: [(day: Date, visits: [BrowserVisit])] {
        let calendar = Calendar.current
        let grouped = Dictionary(grouping: store.search(query)) { calendar.startOfDay(for: $0.lastVisited) }
        return grouped.keys.sorted(by: >).map { ($0, grouped[$0] ?? []) }
    }

    /// The search field looks through the history; the closed pages keep their
    /// own list behind "Show all".
    private var closedEntries: [ClosedPage] {
        query.isEmpty ? closed.entries : []
    }

    var body: some View {
        if embedded {
            pane
        } else {
            NavigationStack { pane }
        }
    }

    private var pane: some View {
        content
            .background(Palette.groupedBackground(scheme).ignoresSafeArea())
            .navigationTitle(embedded ? Text(verbatim: "") : Text("history.title"))
            .navigationBarTitleDisplayMode(.inline)
            .searchable(
                text: $query,
                placement: .navigationBarDrawer(displayMode: .automatic),
                prompt: Text("history.search")
            )
            .confirmationDialog(
                Text("archive.clear_title"),
                isPresented: $confirmClearClosed,
                titleVisibility: .visible
            ) {
                Button(role: .destructive) {
                    closed.removeAll()
                } label: {
                    Text("archive.clear")
                }
                // A destructive dialog always offers its way back. The cancel
                // role alone is dropped from the popup iOS 26 draws this as, so
                // the way back is a plain button that only closes the dialog.
                Button("common.cancel") {}
            } message: {
                Text("archive.clear_message")
            }
            .toolbar {
                if !embedded {
                    ToolbarItem(placement: .confirmationAction) {
                        ToolbarIconButton(systemName: "xmark", accessibilityKey: "common.done") {
                            dismiss()
                        }
                    }
                }
            }
    }

    @ViewBuilder
    private var content: some View {
        let days = days
        let closed = closedEntries
        if days.isEmpty && closed.isEmpty {
            emptyState
        } else {
            // A List, not a stack of cards: the swipe to delete an entry is the
            // system's own, and only a List has it.
            List {
                if !closed.isEmpty {
                    recentlyClosedSection(closed)
                }
                ForEach(days, id: \.day) { group in
                    Section {
                        ForEach(group.visits) { visit in
                            row(visit)
                        }
                    } header: {
                        dayLabel(group.day)
                    }
                }
            }
            .listStyle(.insetGrouped)
            .scrollContentBackground(.hidden)
            .scrollDismissesKeyboard(.immediately)
        }
    }

    /// The pages the browser closed, newest first, above the history. Five
    /// stand here; the rest open on a list of their own.
    private func recentlyClosedSection(_ entries: [ClosedPage]) -> some View {
        Section {
            ForEach(entries.prefix(Self.closedShown)) { page in
                SwipeToDeleteRow(
                    scheme: scheme,
                    onOpen: { onOpenClosed(page) },
                    onDelete: { closed.remove(id: page.id) }
                ) {
                    ClosedPageRow(page: page)
                }
                .listRowBackground(Palette.cell(scheme))
                .listRowSeparatorTint(Palette.separator(scheme))
            }
            if entries.count > Self.closedShown {
                NavigationLink {
                    ClosedPagesView(onOpen: onOpenClosed)
                } label: {
                    Text("archive.show_all")
                        .zenFont(15, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                }
                .listRowBackground(Palette.cell(scheme))
                .listRowSeparatorTint(Palette.separator(scheme))
            }
            Button(role: .destructive) {
                confirmClearClosed = true
            } label: {
                Text("archive.clear")
                    .zenFont(15, weight: .medium, design: .rounded)
            }
            .listRowBackground(Palette.cell(scheme))
            .listRowSeparatorTint(Palette.separator(scheme))
        } header: {
            sectionLabel("archive.recently_closed")
        }
    }

    private func sectionLabel(_ title: LocalizedStringKey) -> some View {
        Text(title)
            .zenFont(12, weight: .semibold, design: .rounded)
            .tracking(0.8)
            .foregroundStyle(Palette.ink(scheme).opacity(0.4))
            .textCase(nil)
    }

    private func dayLabel(_ day: Date) -> some View {
        Text(verbatim: HistoryDayHeader.text(for: day))
            .zenFont(12, weight: .semibold, design: .rounded)
            .tracking(0.8)
            .foregroundStyle(Palette.ink(scheme).opacity(0.4))
            .textCase(nil)
    }

    private func row(_ visit: BrowserVisit) -> some View {
        SwipeToDeleteRow(
            scheme: scheme,
            onOpen: {
                onOpen(visit)
                dismiss()
            },
            onDelete: { store.remove(visit) }
        ) {
            HStack(spacing: 12) {
                Favicon(urlString: visit.url, size: 26)
                VStack(alignment: .leading, spacing: 1) {
                    Text(verbatim: visit.title.isEmpty ? visit.host : visit.title)
                        .zenFont(15.5, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                        .lineLimit(1)
                    Text(verbatim: secondaryText(visit))
                        .zenFont(12, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .contentShape(Rectangle())
        }
        .listRowBackground(Palette.cell(scheme))
        .listRowSeparatorTint(Palette.separator(scheme))
        .accessibilityHint(Text(verbatim: visit.url))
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

/// One grouped row that swipes aside to reveal Delete, inside the card that
/// holds it.
///
/// The list's own swipe carries the row's background out of the card with the
/// finger: a grouped card lost its rounded corner and the row's name was cut
/// at the screen's edge. This one leaves the card where it is and slides only
/// what the row shows, so the action stays inside the card and its corners
/// stay round. The card's colour is the List's own row background.
struct SwipeToDeleteRow<Content: View>: View {
    let scheme: ColorScheme
    var onOpen: () -> Void
    var onDelete: () -> Void
    @ViewBuilder var content: () -> Content

    @State private var offset: CGFloat = 0
    @State private var axis: Axis?
    @State private var dragStart: CGFloat = 0
    @State private var width: CGFloat = 0

    /// How much of the row the action takes once it is open.
    private static var actionWidth: CGFloat { 92 }
    private static var settle: Animation { .spring(duration: 0.28, bounce: 0.14) }

    private enum Axis { case sideways, elsewhere }

    private var isOpen: Bool { offset < -1 }

    var body: some View {
        content()
            .padding(.vertical, 3)
            // At least the height of the action a swipe reveals, so the bin
            // and its word are never cut by the row's own edge.
            .frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
            .contentShape(Rectangle())
            .offset(x: offset)
            // Only the strip the row has uncovered tells the action; it lies
            // over the row, past where the row's own content has gone.
            .overlay(alignment: .trailing) {
                action
                    .frame(width: max(0, -offset), alignment: .trailing)
                    .clipped()
                    .allowsHitTesting(offset < -20)
            }
            .onTapGesture {
                if isOpen {
                    withAnimation(Self.settle) { offset = 0 }
                } else {
                    onOpen()
                }
            }
            // The row clips what slides: one that ran on into the card's edge
            // cut its name and squared the card's corner.
            .clipped()
            .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
            .simultaneousGesture(drag)
            .accessibilityAddTraits(.isButton)
            .accessibilityAction(named: Text("history.delete")) { onDelete() }
    }

    private var action: some View {
        Button {
            delete()
        } label: {
            VStack(spacing: 2) {
                Image(systemName: "trash")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(Palette.onInk(scheme))
                    .frame(width: 31, height: 31)
                    .background(Circle().fill(Palette.ink(scheme)))
                Text("history.delete")
                    .zenFont(10, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                    .lineLimit(1)
            }
            .frame(width: Self.actionWidth)
            .frame(maxHeight: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    private var drag: some Gesture {
        // Measured on the screen, not on the row: the row moves under the
        // finger as it is dragged, so in its own space the finger would seem
        // to stand still.
        DragGesture(minimumDistance: 12, coordinateSpace: .global)
            .onChanged { value in
                if axis == nil {
                    axis = abs(value.translation.width) > abs(value.translation.height)
                        ? .sideways
                        : .elsewhere
                    // From where the row already is: a second pull on an open
                    // row carries on from the action, not from zero.
                    dragStart = offset
                }
                guard axis == .sideways else { return }
                let target = dragStart + value.translation.width
                if target >= 0 {
                    offset = 0
                } else if target >= -Self.actionWidth {
                    offset = target
                } else {
                    // Past the action it gives a little, so a throw can take
                    // the row away without it running off on its own.
                    offset = max(
                        -(width > 0 ? width : 320),
                        -Self.actionWidth + (target + Self.actionWidth) * 0.4
                    )
                }
            }
            .onEnded { value in
                let sideways = axis == .sideways
                axis = nil
                guard sideways else { return }
                // Pulled well past the action, the row goes at once.
                let reach = -(dragStart + value.translation.width)
                if reach >= Self.actionWidth * 2.2 {
                    delete()
                } else if offset <= -Self.actionWidth * 0.45 || value.velocity.width < -320 {
                    withAnimation(Self.settle) { offset = -Self.actionWidth }
                } else {
                    withAnimation(Self.settle) { offset = 0 }
                }
            }
    }

    private func delete() {
        withAnimation(.easeIn(duration: 0.16)) { offset = -(width > 0 ? width : 400) }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(170))
            onDelete()
        }
    }
}
