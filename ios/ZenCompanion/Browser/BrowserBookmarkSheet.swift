import SwiftUI

/// The browser's bookmark sheet: `BookmarkSaveSheet` on the page's draft.
/// ✓ saves (or moves a saved page) and closes; a failure stays in the sheet.
struct BrowserBookmarkSheet: View {
    @State var draft: MiniBrowserModel.BookmarkDraft
    let model: MiniBrowserModel
    let scheme: ColorScheme

    @Environment(\.dismiss) private var dismiss
    @State private var saving = false
    @State private var error: String?

    var body: some View {
        BookmarkSaveSheet(
            title: $draft.title,
            pageURL: draft.url,
            sources: draft.sources,
            trees: draft.trees,
            destination: $draft.destination,
            titleEditable: draft.existing == nil,
            isSaving: saving,
            error: error,
            onCancel: { dismiss() },
            onSave: save
        )
        .presentationDetents([.medium, .large])
    }

    private func save() {
        saving = true
        error = nil
        Task {
            let failure = await model.commitBookmark(draft)
            saving = false
            if let failure {
                error = failure
            } else {
                dismiss()
            }
        }
    }
}
