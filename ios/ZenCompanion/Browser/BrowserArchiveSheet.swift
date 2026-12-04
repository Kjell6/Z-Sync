import SwiftUI

/// The browser's archive: the pages this phone closed, and the browsing
/// history one toolbar button away.
///
/// The sheet owns the one navigation stack: closed tabs are its root and the
/// history is pushed on top, so no second bar stacks under the first. History
/// and Done sit in different toolbar placements, so iOS 26 draws them as two
/// separate glass buttons instead of one capsule.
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
        // Leading, so the history is its own glass button on the left; Done
        // keeps the trailing confirmation placement and its own capsule.
        ToolbarItem(placement: .topBarLeading) {
            Button {
                showsHistory = true
            } label: {
                Text("archive.history")
            }
        }
        ToolbarItem(placement: .confirmationAction) {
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
