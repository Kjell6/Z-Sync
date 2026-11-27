import SwiftUI

/// The browser's history sheet: this phone's pages and the Zen archive behind
/// one switch. Signed out there is no archive, so only the phone's history
/// stands and the switch is gone.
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
                .toolbar {
                    // With both histories the switch takes the title's place;
                    // with only this phone's, the sheet carries the history's
                    // own title there.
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
                            Text("history.title")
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
            BrowserHistoryView(onOpen: onOpen, embedded: true)
        }
    }
}
