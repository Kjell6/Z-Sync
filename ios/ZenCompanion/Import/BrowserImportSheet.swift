import SwiftUI

/// What another browser sent: how much of it is new, and the button that adds
/// it. Closing the sheet before that leaves everything as it was.
struct BrowserImportSheet: View {
    let model: BrowserImportModel
    /// Only then is there a Zen account to mention.
    let isSignedIn: Bool
    let onClose: () -> Void

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        NavigationStack {
            content
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(Palette.groupedBackground(scheme).ignoresSafeArea())
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        ToolbarIconButton(systemName: "xmark", accessibilityKey: "common.done", action: onClose)
                    }
                }
        }
        .onDisappear { model.cancel() }
    }

    private var title: Text {
        if let name = model.sourceName { return Text("import.from \(name)") }
        return Text("import.title")
    }

    @ViewBuilder
    private var content: some View {
        switch model.phase {
        case .reading:
            VStack(spacing: 14) {
                ProgressView().controlSize(.large)
                Text("import.reading")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
                if model.received > 0 {
                    Text(model.received, format: .number)
                        .zenFont(15, design: .rounded)
                        .monospacedDigit()
                        .foregroundStyle(Palette.ink(scheme).opacity(0.62))
                        .contentTransition(.numericText())
                }
            }
            .accessibilityElement(children: .combine)
        case .review(let summary) where summary.hasNews:
            page(summary, note: isSignedIn ? "import.note" : nil) {
                PrimaryCapsuleButton(titleKey: "import.add", scheme: scheme) {
                    model.save()
                    if case .finished = model.phase { AppServices.haptics.mediumImpact() }
                }
            }
        case .review(let summary) where summary.historyWasCut:
            message(
                "clock",
                title: "import.nothing_new",
                detail: "import.history_limit \(BrowserHistoryStore.maxEntries)"
            )
        case .review:
            message("checkmark.circle", title: "import.nothing_new", detail: "import.nothing_new.detail")
        case .finished(let summary):
            page(summary, heading: "import.finished") {
                PrimaryCapsuleButton(titleKey: "common.done", scheme: scheme, action: onClose)
            }
        case .readFailed:
            message("exclamationmark.circle", title: "import.failed", detail: "import.failed.detail")
        case .saveFailed:
            message("exclamationmark.circle", title: "import.failed", detail: "import.save_failed.detail")
        case .historyFailed:
            message("exclamationmark.circle", title: "import.failed", detail: "import.history_failed.detail")
        }
    }

    private func message(_ symbol: String, title: LocalizedStringKey, detail: LocalizedStringKey) -> some View {
        ContentUnavailableView {
            Label(title, systemImage: symbol)
        } description: {
            Text(detail)
        }
    }

    // MARK: - The counts

    private func page(
        _ summary: BrowserImport.Summary,
        heading: LocalizedStringKey? = nil,
        note: LocalizedStringKey? = nil,
        @ViewBuilder button: () -> some View
    ) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                if let heading {
                    Label(heading, systemImage: "checkmark.circle.fill")
                        .zenFont(17, weight: .semibold, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                        .padding(.horizontal, 4)
                }
                let rows = rows(summary)
                if !rows.isEmpty {
                    VStack(spacing: 0) {
                        ForEach(rows) { row in
                            if row.id != rows.first?.id {
                                Rectangle()
                                    .fill(Palette.separator(scheme))
                                    .frame(height: 0.5)
                                    .padding(.leading, ListRowMetrics.hairlineLeading)
                            }
                            ListRow(
                                title: Text(row.title),
                                systemImage: row.symbol,
                                subtitle: row.detail,
                                tint: Palette.ink(scheme),
                                secondary: Palette.ink(scheme).opacity(0.5)
                            ) {
                                Text(row.count, format: .number)
                                    .zenFont(16, weight: .semibold, design: .rounded)
                                    .monospacedDigit()
                                    .foregroundStyle(Palette.ink(scheme))
                            }
                            .accessibilityElement(children: .combine)
                        }
                    }
                    .groupedCard(scheme)
                }

                if let note {
                    Text(note)
                        .zenFont(13, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.62))
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 4)
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 16)
        }
        .scrollBounceBehavior(.basedOnSize)
        // At the bottom, where the onboarding and What's New have theirs.
        .safeAreaInset(edge: .bottom) {
            button()
                .padding(.horizontal, 24)
                .padding(.bottom, 12)
        }
    }

    private struct Row: Identifiable {
        let id: String
        let title: LocalizedStringKey
        let symbol: String
        let count: Int
        let detail: Text?
    }

    /// The kinds that bring something new. What the app has already, or the
    /// reader left out in the other browser, has no row.
    private func rows(_ summary: BrowserImport.Summary) -> [Row] {
        func row(_ id: String, _ title: LocalizedStringKey, _ symbol: String, _ count: BrowserImport.Count, cut: Bool = false) -> Row? {
            guard count.new > 0 || cut else { return nil }
            let detail = cut ? Text("import.history_limit \(BrowserHistoryStore.maxEntries)") : nil
            return Row(id: id, title: title, symbol: symbol, count: count.new, detail: detail)
        }
        return [
            row("bookmarks", "bookmarks.title", "bookmark", summary.bookmarks),
            row("readingList", "import.reading_list", "eyeglasses", summary.readingList),
            row("history", "history.title", "clock", summary.history, cut: summary.historyWasCut),
        ].compactMap { $0 }
    }
}
