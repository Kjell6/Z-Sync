import BrowserKit
import SwiftUI
import UIKit

/// Apple's browser-to-browser transfer, from iOS 26.4 on. The system shows
/// which browsers can send, opens the chosen one to export, and then opens
/// this app again with a token for the data. Nothing is kept between the two
/// steps: the app may have been ended in between, and a transfer the reader
/// abandons in the other browser simply never arrives.
///
/// iOS only: Android has no such exchange.
@MainActor
enum BrowserImportTransfer {
    /// `BEBrowserDataImportManager.userActivityType`, spelled out because the
    /// symbol needs iOS 26.4. Also listed in the Info.plist.
    static let activityType = "BEBrowserDataExchangeImportActivity"

    static var isAvailable: Bool {
        if #available(iOS 26.4, *) { return true }
        return false
    }

    /// The system's sheet with the browsers to choose from.
    static func start() {
        guard #available(iOS 26.4, *), !isAsking else { return }
        isAsking = true
        Task {
            defer { isAsking = false }
            let manager = BEBrowserDataImportManager(scene: scene)
            // Throws when the reader closes the sheet, with the same code as a
            // failed import, so there is nothing to tell them.
            _ = try? await manager.requestImport(for: BEImportMetadata(supportForImportFromFiles: false))
        }
    }

    private static var isAsking = false

    /// The other browser is done: reads what it sent and shows it.
    static func receive(_ activity: NSUserActivity) {
        guard #available(iOS 26.4, *),
              let token = activity.userInfo?[BEBrowserDataImportManager.importTokenUserInfoKey] as? UUID
        else { return }
        let manager = BEBrowserDataImportManager(scene: scene)
        let model = BrowserImportModel { progress in
            try await read(manager.importBrowserData(token: token), progress: progress)
        }
        model.start()
        Task { await present(model) }
    }

    /// Runs off the main thread; a long history is many thousand entries.
    @available(iOS 26.4, *)
    nonisolated private static func read(
        _ stream: AsyncThrowingStream<BEBrowserData, any Error>,
        progress: @Sendable (BrowserImportBatch) async -> Void
    ) async throws -> BrowserImportBatch {
        var batch = BrowserImportBatch()
        for try await data in stream {
            batch.add(data)
            if batch.received == 1 || batch.received.isMultiple(of: 250) { await progress(batch) }
        }
        // A cancelled task ends the stream without an error.
        try Task.checkCancellation()
        return batch
    }

    private static var scene: UIWindowScene? {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        return scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
    }

    // MARK: - Showing it

    /// In front of whatever is open: the app comes back as it was left, often
    /// with the settings sheet the import was started from.
    private static func present(_ model: BrowserImportModel) async {
        let host = UIHostingController(rootView: AnyView(EmptyView()))
        host.rootView = AnyView(BrowserImportSheet(model: model, isSignedIn: AccountStore.load() != nil) { [weak host] in
            host?.dismiss(animated: true)
        })
        if let sheet = host.sheetPresentationController {
            sheet.detents = [.medium(), .large()]
            sheet.prefersGrabberVisible = true
        }
        // A launch, or another sheet on its way out, can leave nothing to
        // present from for a moment.
        for _ in 0..<40 {
            if let presenter = BrowserDownloads.topViewController(), !presenter.isBeingPresented {
                presenter.present(host, animated: true)
                if host.presentingViewController != nil { return }
            }
            try? await Task.sleep(for: .milliseconds(250))
        }
        model.cancel()
    }
}

@available(iOS 26.4, *)
extension BrowserImportBatch {
    mutating func add(_ data: BEBrowserData) {
        if sourceName == nil {
            sourceName = Self.sourceName(
                bundleID: data.sourceApplicationBundleIdentifier,
                name: data.sourceApplicationLocalizedName
            )
        }
        switch data {
        case let bookmark as BEBrowserDataBookmark:
            add(Bookmark(
                id: bookmark.identifier,
                parentID: bookmark.parentIdentifier,
                isFolder: bookmark.isFolder,
                title: bookmark.title,
                url: bookmark.url?.absoluteString
            ))
        case let item as BEBrowserDataReadingListItem:
            add(ReadingListItem(title: item.title, url: item.url.absoluteString))
        case let visit as BEBrowserDataHistoryVisit:
            addVisit(
                visit.url,
                title: visit.title ?? "",
                at: visit.dateOfLastVisit,
                visits: Int(clamping: visit.visitCount),
                loaded: visit.loadedSuccessfully
            )
        default:
            // Extensions, which belong to the other browser.
            break
        }
    }
}
