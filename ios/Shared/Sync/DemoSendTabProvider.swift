import Foundation

/// The provider the app and the ShareExtension ask for: the account's real
/// service, or demo mode's fake one. Both processes read the same account, so
/// they always agree.
enum SendTabProviders {
    static func current() -> any SendTabProviding {
        AccountStore.isDemo ? DemoSendTabProvider() : SendTabService.shared
    }
}

/// Demo mode's Send Tab: two made-up devices, a send that succeeds after a
/// moment, and nothing to receive. No network.
actor DemoSendTabProvider: SendTabProviding {
    /// Icon types follow the Firefox device list: desktop, mobile, tablet.
    static let demoDevices: [SendTabDevice] = [
        SendTabDevice(
            id: "demo-macbook",
            name: "Zen on MacBook Pro",
            type: "desktop",
            keysBlob: "demo"
        ),
        SendTabDevice(
            id: "demo-pixel",
            name: "Firefox on Pixel",
            type: "mobile",
            keysBlob: "demo"
        )
    ]

    private let sendDelay: Duration

    init(sendDelay: Duration = .milliseconds(600)) {
        self.sendDelay = sendDelay
    }

    func registerIfNeeded() async throws {}

    func devices() async throws -> [SendTabDevice] { Self.demoDevices }

    func send(url: URL, title: String, to device: SendTabDevice) async throws {
        guard let scheme = url.scheme?.lowercased(), scheme == "http" || scheme == "https" else {
            throw SendTabError.invalidURL
        }
        try? await Task.sleep(for: sendDelay)
    }

    func receive() async throws {}

    func drainInbox() async -> [ReceivedTab] { [] }

    func reset(session: String?) async {}
}
