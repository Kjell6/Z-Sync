import Network
import SwiftUI

/// Covers the web view when a page can't load. The address bar and the bottom
/// bar stay, so a typo can be fixed in place. Offline waits for the network
/// to come back and then retries once by itself.
struct BrowserErrorPanel: View {
    let error: BrowserPageError
    /// Host of the failed address, for the title.
    let host: String
    var onRetry: () -> Void
    /// Only a certificate error and a site with no HTTPS offer a way past:
    /// the reader accepts the site's certificate, or the plain connection,
    /// after a confirmation and the page loads.
    var onVisitAnyway: () -> Void

    @Environment(\.colorScheme) private var scheme
    @State private var confirmingVisit = false

    var body: some View {
        // The panel covers the web view, so it takes the page's pull to
        // refresh over: a pull retries the failed address. The content sits
        // in a scroll view of the panel's own height, so the pull has
        // something to drag.
        GeometryReader { proxy in
            ScrollView {
                Group {
                    if error == .offline {
                        offlineText
                    } else {
                        unavailable
                    }
                }
                .frame(width: proxy.size.width, height: proxy.size.height)
            }
            .refreshable {
                onRetry()
                // The spinner stays a moment, as the page's own pull does.
                try? await Task.sleep(for: .milliseconds(600))
            }
        }
        .background(Palette.background(scheme))
        .task(id: error) {
            guard error == .offline else { return }
            if await Self.connectionReturned() {
                onRetry()
            }
        }
        // An alert, not a confirmation dialog: the dialog draws as a menu here
        // and leaves its Cancel out, which is no way to answer a security
        // question. Both answers stay on screen.
        .alert(
            error == .httpsUnavailable
                ? Text("browser.error.https_unavailable.confirm_title")
                : Text("browser.error.insecure.confirm_title"),
            isPresented: $confirmingVisit
        ) {
            Button(role: .destructive) {
                onVisitAnyway()
            } label: {
                error == .httpsUnavailable
                    ? Text("browser.error.https_unavailable.confirm_button")
                    : Text("browser.error.insecure.confirm_button")
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            error == .httpsUnavailable
                ? Text("browser.error.https_unavailable.confirm_message \(host)")
                : Text("browser.error.insecure.message \(host)")
        }
    }

    /// The offline page as the system browser draws it: one sentence of plain
    /// grey system type, centred near the top of the page. No glyph, no
    /// button; the page retries by itself once the network returns.
    private var offlineText: some View {
        GeometryReader { proxy in
            Text(String(format: String(localized: "browser.error.offline.title"), UIDevice.current.model))
                .font(.title3)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: 420)
                .padding(.horizontal, 32)
                .position(x: proxy.size.width / 2, y: proxy.size.height * 0.2)
        }
    }

    /// A page that can't load is an empty state, drawn by the system: a glyph,
    /// a title and a line. Reload is the address bar's, or a pull. A
    /// certificate error alone leaves the reader a quiet way past it.
    private var unavailable: some View {
        ContentUnavailableView {
            Label {
                title
            } icon: {
                Image(systemName: symbol)
            }
        } description: {
            message
        } actions: {
            if error == .insecure {
                Button("browser.error.insecure.visit_anyway") {
                    confirmingVisit = true
                }
            } else if error == .httpsUnavailable {
                Button("browser.error.https_unavailable.action") {
                    confirmingVisit = true
                }
            }
        }
    }

    private var symbol: String {
        switch error {
        case .offline: return "wifi.slash"
        case .hostNotFound: return "globe"
        case .notResponding: return "clock"
        case .insecure: return "exclamationmark.shield"
        case .httpsUnavailable: return "lock.slash"
        case .crashed: return "exclamationmark.triangle"
        }
    }

    private var title: Text {
        switch error {
        case .offline: return Text("browser.error.offline.title")
        case .hostNotFound: return Text("browser.error.host_not_found.title \(host)")
        case .notResponding: return Text("browser.error.not_responding.title \(host)")
        case .insecure: return Text("browser.error.insecure.title")
        case .httpsUnavailable: return Text("browser.error.https_unavailable.title \(host)")
        case .crashed: return Text("browser.error.crashed.title")
        }
    }

    private var message: Text {
        switch error {
        case .offline: return Text("browser.error.offline.message")
        case .hostNotFound: return Text("browser.error.host_not_found.message")
        case .notResponding: return Text("browser.error.not_responding.message")
        case .insecure: return Text("browser.error.insecure.message \(host)")
        case .httpsUnavailable: return Text("browser.error.https_unavailable.message")
        case .crashed: return Text("browser.error.crashed.message")
        }
    }

    /// True once the network is usable. A path that already reads as
    /// satisfied counts too: it may have come back before the panel
    /// appeared. The panel retries once per error, so a network that
    /// reads as up but still fails can't loop.
    private static func connectionReturned() async -> Bool {
        let monitor = NWPathMonitor()
        let statuses = AsyncStream<NWPath.Status> { continuation in
            monitor.pathUpdateHandler = { continuation.yield($0.status) }
            continuation.onTermination = { _ in
                monitor.pathUpdateHandler = nil
                monitor.cancel()
            }
            monitor.start(queue: DispatchQueue(label: "de.kjell.zencompanion.connectivity"))
        }
        for await status in statuses where status == .satisfied {
            return true
        }
        return false
    }
}
