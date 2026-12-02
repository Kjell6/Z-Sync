import SwiftUI

/// The browser's archive: this phone's history and recently closed pages on
/// one side, the Zen archive behind one switch. Signed out there is no archive
/// to read, so only the phone's side stands and the switch is gone.
///
/// Both lists keep their own content and search; the sheet owns the one
/// navigation stack, so no second bar stacks under the first.
struct BrowserArchiveSheet: View {
    let allSpaces: [ZenSpace]
    let scheme: ColorScheme
    /// Whether the account's synced archive is offered. Signed out there is no
    /// account to read it from, so the switch is hidden.
    var canSave = true
    var onOpen: (BrowserVisit) -> Void
    var onOpenClosed: (ClosedPage) -> Void
    var onOpenURL: (URL, ZenSpace) -> Void

    private enum Source: String, CaseIterable, Identifiable {
        case phone
        case zen

        var id: String { rawValue }

        var title: LocalizedStringKey {
            switch self {
            case .phone: "This iPhone"
            case .zen: "Zen"
            }
        }
    }

    @State private var source = Source.phone
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            sourceContent
                .background(Palette.groupedBackground(scheme).ignoresSafeArea())
                .navigationBarTitleDisplayMode(.inline)
                .navigationTitle(Text("archive.title"))
                .toolbar {
                    // With both sides the switch takes the title's place; with
                    // only this phone's, the sheet carries the title there.
                    ToolbarItem(placement: .principal) {
                        if canSave {
                            Picker("History source", selection: $source) {
                                ForEach(Source.allCases) { source in
                                    Text(source.title).tag(source)
                                }
                            }
                            .pickerStyle(.segmented)
                            .frame(width: 200)
                        } else {
                            Text("archive.title")
                                .zenFont(16, weight: .semibold, design: .rounded)
                        }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        ToolbarIconButton(systemName: "xmark", accessibilityKey: "common.done") {
                            dismiss()
                        }
                    }
                }
        }
    }

    @ViewBuilder
    private var sourceContent: some View {
        if canSave, source == .zen {
            SyncedActivitySheet(
                allSpaces: allSpaces,
                scheme: scheme,
                onOpenURL: onOpenURL,
                embedded: true
            )
        } else {
            BrowserHistoryView(
                onOpen: onOpen,
                onOpenClosed: { page in
                    // A reopened page is the browser's to show, so the sheet
                    // goes, also when the list was pushed on top of it.
                    onOpenClosed(page)
                    dismiss()
                },
                embedded: true
            )
        }
    }
}
