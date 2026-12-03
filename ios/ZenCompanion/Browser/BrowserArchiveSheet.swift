import SwiftUI

/// The browser's archive: the pages this phone closed, and the browsing
/// history a tap away behind the toolbar's "…" menu.
///
/// The sheet owns the one navigation stack: closed tabs are its root and the
/// history is pushed on top, so no second bar stacks under the first.
struct BrowserArchiveSheet: View {
    // The Zen archive's side is hidden for now: this sheet shows only this
    // phone's content. These inputs and the account's data stay untouched so
    // the switch can come back without a new call site.
    let allSpaces: [ZenSpace]
    let scheme: ColorScheme
    var canSave = true
    var onOpen: (BrowserVisit) -> Void
    var onOpenClosed: (ClosedPage) -> Void
    var onOpenURL: (URL, ZenSpace) -> Void

    @State private var showsHistory = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ClosedPagesView(onOpen: openClosed)
                .background(Palette.groupedBackground(scheme).ignoresSafeArea())
                .navigationBarTitleDisplayMode(.inline)
                .navigationTitle(Text("archive.title"))
                .toolbar { toolbar }
                .navigationDestination(isPresented: $showsHistory) {
                    BrowserHistoryView(onOpen: openVisit)
                }
        }
    }

    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .principal) {
            Text("archive.title")
                .zenFont(16, weight: .semibold, design: .rounded)
        }
        ToolbarItemGroup(placement: .confirmationAction) {
            // History is not a second side of the sheet (the old segment); it
            // hides behind "…" so the archive opens on the closed tabs alone.
            Menu {
                Button {
                    showsHistory = true
                } label: {
                    Label {
                        Text(verbatim: "History")
                    } icon: {
                        Image(systemName: "clock")
                    }
                }
            } label: {
                Image(systemName: "ellipsis.circle")
                    .font(.system(size: 16, weight: .semibold))
            }
            .accessibilityLabel(Text(verbatim: "More"))
            ToolbarIconButton(systemName: "xmark", accessibilityKey: "common.done") {
                dismiss()
            }
        }
    }

    /// A reopened page is the browser's to show, so the sheet goes with it.
    private func openClosed(_ page: ClosedPage) {
        onOpenClosed(page)
        dismiss()
    }

    /// A history entry opens in the page behind the sheet; close it so the
    /// page is not left hidden.
    private func openVisit(_ visit: BrowserVisit) {
        onOpen(visit)
        dismiss()
    }
}
