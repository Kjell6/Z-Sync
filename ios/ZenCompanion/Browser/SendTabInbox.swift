import Foundation
import Observation
import os

/// Whether the page menu offers "Send to Device": a signed-in account (demo
/// included), an http(s) page, and never in private browsing.
enum SendToDeviceMenu {
    static func isVisible(signedIn: Bool, isPrivate: Bool, url: URL?) -> Bool {
        guard signedIn, !isPrivate, let scheme = url?.scheme?.lowercased() else { return false }
        return scheme == "http" || scheme == "https"
    }
}

/// The short line after tabs arrive. One tab names its sender; several from
/// one sender count them; anything mixed or unnamed speaks of other devices.
enum SendTabHint {
    static func text(for tabs: [ReceivedTab]) -> String? {
        guard !tabs.isEmpty else { return nil }
        if tabs.count == 1 {
            guard let name = name(of: tabs[0]) else {
                return String(localized: "send_tab.hint_unknown")
            }
            return String(format: String(localized: "send_tab.hint_one"), name)
        }
        let names = tabs.compactMap(name(of:))
        if names.count == tabs.count, Set(names).count == 1, let name = names.first {
            return String(format: String(localized: "send_tab.hint_many"), tabs.count, name)
        }
        return String(format: String(localized: "send_tab.hint_many_other"), tabs.count)
    }

    private static func name(of tab: ReceivedTab) -> String? {
        guard let name = tab.fromDeviceName?.trimmingCharacters(in: .whitespacesAndNewlines),
              !name.isEmpty else { return nil }
        return name
    }
}

/// Hands received tabs to the open pages: every tab becomes a page, oldest
/// first, so the newest is the one on screen and none is dropped.
enum SendTabArrival {
    @MainActor
    @discardableResult
    static func open(_ tabs: [ReceivedTab], in pages: OpenPagesStore) -> Int {
        for tab in tabs {
            pages.open(url: tab.url, title: tab.title)
        }
        return tabs.count
    }

    /// Whether a receive should put the browser on screen: pages arrived and
    /// no browser is up. An open browser already shows the newest page.
    static func opensBrowser(opened: Int, browserIsOpen: Bool) -> Bool {
        opened > 0 && !browserIsOpen
    }
}

/// Tabs other devices sent here. The app asks for them on launch and on every
/// return to the foreground; what it finds waits in `pending` until the
/// browser takes it, so a drain can never lose a tab because the UI was not
/// ready yet.
@MainActor
@Observable
final class SendTabInbox {
    static let shared = SendTabInbox()

    /// The arrival hint, for the browser's toast. Nil once it has had its
    /// three seconds or the browser has not been on screen to show it.
    private(set) var hint: String?
    /// Received tabs not yet handed to the browser. Opened on arrival when the
    /// browser is ready; kept here otherwise and opened the next time it is.
    private(set) var pending: [ReceivedTab] = []

    @ObservationIgnored private var hintTask: Task<Void, Never>?
    @ObservationIgnored private var receiving = false
    @ObservationIgnored private let hintDuration: TimeInterval

    init(hintDuration: TimeInterval = 3) {
        self.hintDuration = hintDuration
    }

    /// Registers (best effort), polls for other devices' tabs and collects
    /// them. Silent when the account or the network says no: a missing tab is
    /// not worth a message. Returns how many pages were opened.
    @discardableResult
    func receive(pages: OpenPagesStore, provider: any SendTabProviding) async -> Int {
        guard !receiving else { return 0 }
        receiving = true
        defer { receiving = false }

        do {
            try await provider.registerIfNeeded()
        } catch {
            os_log("SendTab: registration failed: %{public}@", log: .default, type: .info, String(describing: error))
        }
        do {
            try await provider.receive()
        } catch {
            os_log("SendTab: receive failed: %{public}@", log: .default, type: .info, String(describing: error))
        }
        let tabs = await provider.drainInbox()
        guard !tabs.isEmpty else { return 0 }
        // Buffer first, then hand them over: if the browser is not ready for
        // them yet, they stay here instead of being dropped.
        pending.append(contentsOf: tabs)
        return consume(into: pages)
    }

    /// Opens everything buffered as pages, oldest first, and puts the arrival
    /// hint on the browser. Safe to call any number of times.
    @discardableResult
    func consume(into pages: OpenPagesStore) -> Int {
        guard !pending.isEmpty else { return 0 }
        let tabs = pending
        pending = []
        SendTabArrival.open(tabs, in: pages)
        announce(SendTabHint.text(for: tabs))
        return tabs.count
    }

    /// The browser showed the hint.
    func dismissHint() {
        hintTask?.cancel()
        hintTask = nil
        hint = nil
    }

    private func announce(_ text: String?) {
        guard let text else { return }
        hintTask?.cancel()
        hint = text
        hintTask = Task { [weak self] in
            guard let self else { return }
            try? await Task.sleep(for: .seconds(hintDuration))
            guard !Task.isCancelled else { return }
            self.hint = nil
        }
    }
}
