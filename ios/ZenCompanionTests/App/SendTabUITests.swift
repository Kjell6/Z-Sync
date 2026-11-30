import XCTest

@testable import ZenCompanion

// The test bundle compiles `Shared` itself, so its own copies of these types
// would shadow the app's. The tests drive the app's Send Tab types on purpose.
private typealias AppTab = ZenCompanion.ReceivedTab
private typealias AppDevice = ZenCompanion.SendTabDevice
private typealias AppSendError = ZenCompanion.SendTabError
private typealias AppSendTabProviding = ZenCompanion.SendTabProviding
private typealias AppDeviceModel = ZenCompanion.SendToDeviceModel
private typealias AppDeviceKind = ZenCompanion.SendToDeviceKind

/// The Send Tab UI rules: where the menu row shows, the arrival hint's
/// wording, the order received pages open in, and the device list's one send
/// at a time.
@MainActor
final class SendTabUITests: XCTestCase {
    private let url = URL(string: "https://example.com/page")!

    private func tab(_ index: Int, from device: String?) -> AppTab {
        AppTab(
            url: URL(string: "https://example.com/\(index)")!,
            title: "Tab \(index)",
            fromDeviceName: device,
            index: index
        )
    }

    private func tempDirectory() -> URL {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        addTeardownBlock { try? FileManager.default.removeItem(at: url) }
        return url
    }

    private func pages() -> OpenPagesStore {
        OpenPagesStore(
            directory: tempDirectory(),
            preferences: FakePreferences(),
            makeModel: { MiniBrowserModel(initialURL: $0, preferences: FakePreferences()) }
        )
    }

    // MARK: - Menu row

    func testMenuRowNeedsAnAccountAWebPageAndNoPrivateBrowsing() {
        XCTAssertTrue(SendToDeviceMenu.isVisible(signedIn: true, isPrivate: false, url: url))
        XCTAssertTrue(SendToDeviceMenu.isVisible(
            signedIn: true,
            isPrivate: false,
            url: URL(string: "http://example.com")
        ))
        XCTAssertFalse(SendToDeviceMenu.isVisible(signedIn: false, isPrivate: false, url: url))
        XCTAssertFalse(SendToDeviceMenu.isVisible(signedIn: true, isPrivate: true, url: url))
        XCTAssertFalse(SendToDeviceMenu.isVisible(
            signedIn: true,
            isPrivate: false,
            url: URL(string: "about:blank")
        ))
        XCTAssertFalse(SendToDeviceMenu.isVisible(signedIn: true, isPrivate: false, url: nil))
    }

    // MARK: - Hint

    func testHintNamesTheOneSender() {
        XCTAssertEqual(
            SendTabHint.text(for: [tab(1, from: "Zen on MacBook Pro")]),
            String(format: String(localized: "send_tab.hint_one"), "Zen on MacBook Pro")
        )
    }

    func testHintForAnUnnamedSenderSpeaksOfAnotherDevice() {
        XCTAssertEqual(
            SendTabHint.text(for: [tab(1, from: nil)]),
            String(localized: "send_tab.hint_unknown")
        )
        XCTAssertEqual(
            SendTabHint.text(for: [tab(1, from: "   ")]),
            String(localized: "send_tab.hint_unknown")
        )
    }

    func testSeveralPagesFromOneSenderAreCountedAndNamed() {
        XCTAssertEqual(
            SendTabHint.text(for: [tab(1, from: "Fox"), tab(2, from: "Fox")]),
            String(format: String(localized: "send_tab.hint_many"), 2, "Fox")
        )
    }

    func testMixedOrUnnamedSendersSpeakOfOtherDevices() {
        XCTAssertEqual(
            SendTabHint.text(for: [tab(1, from: "Fox"), tab(2, from: "Zen")]),
            String(format: String(localized: "send_tab.hint_many_other"), 2)
        )
        XCTAssertEqual(
            SendTabHint.text(for: [tab(1, from: "Fox"), tab(2, from: nil)]),
            String(format: String(localized: "send_tab.hint_many_other"), 2)
        )
        XCTAssertNil(SendTabHint.text(for: []))
    }

    // MARK: - Receiving

    func testReceivedTabsOpenInOrderAndTheNewestIsOnScreen() async {
        let inbox = SendTabInbox()
        let provider = FakeSendTabProvider(inbox: [
            tab(1, from: "Zen on MacBook Pro"),
            tab(2, from: "Zen on MacBook Pro")
        ])
        let store = pages()

        let opened = await inbox.receive(pages: store, provider: provider)

        XCTAssertEqual(opened, 2)
        XCTAssertEqual(store.pages.compactMap(\.url?.path), ["/1", "/2"])
        XCTAssertEqual(store.active?.url?.path, "/2")
        XCTAssertEqual(
            inbox.hint,
            String(format: String(localized: "send_tab.hint_many"), 2, "Zen on MacBook Pro")
        )
    }

    /// An arrival with no browser up opens the browser on the newest page;
    /// with one up, the pages are only added (the open browser switches).
    func testArrivalOpensTheBrowserOnlyWithPagesAndNoneOpen() {
        XCTAssertTrue(SendTabArrival.opensBrowser(opened: 1, browserIsOpen: false))
        XCTAssertTrue(SendTabArrival.opensBrowser(opened: 3, browserIsOpen: false))
        XCTAssertFalse(SendTabArrival.opensBrowser(opened: 3, browserIsOpen: true))
        XCTAssertFalse(SendTabArrival.opensBrowser(opened: 0, browserIsOpen: false))
    }

    func testNothingArrivedMeansNoPagesAndNoHint() async {
        let inbox = SendTabInbox()
        let store = pages()

        await inbox.receive(pages: store, provider: FakeSendTabProvider())

        XCTAssertTrue(store.pages.isEmpty)
        XCTAssertNil(inbox.hint)
        XCTAssertTrue(inbox.pending.isEmpty)
    }

    func testConsumeIsDoneOnceThePagesAreOpen() async {
        let inbox = SendTabInbox()
        let store = pages()

        await inbox.receive(pages: store, provider: FakeSendTabProvider(inbox: [tab(1, from: "Fox")]))
        let openedAgain = inbox.consume(into: store)

        XCTAssertEqual(openedAgain, 0)
        XCTAssertEqual(store.pages.count, 1)
    }

    /// A failed poll keeps what the service already buffered for the next look.
    func testAFailedReceiveStillOpensTheBufferedTabs() async {
        let inbox = SendTabInbox()
        let provider = FakeSendTabProvider(inbox: [tab(1, from: "Fox")], receiveError: AppSendError.server("offline"))
        let store = pages()

        await inbox.receive(pages: store, provider: provider)

        XCTAssertEqual(store.pages.compactMap(\.url?.path), ["/1"])
        XCTAssertNotNil(inbox.hint)
    }

    // MARK: - Device list

    func testListShowsTheDevicesTheServiceReturns() async {
        let provider = FakeSendTabProvider(devices: [
            AppDevice(id: "mac", name: "Zen on MacBook Pro", type: "desktop", keysBlob: "a"),
            AppDevice(id: "pixel", name: "Firefox on Pixel", type: "mobile", keysBlob: "b")
        ])
        let model = AppDeviceModel(provider: provider, url: url, title: "Example")

        await model.start()

        XCTAssertEqual(model.phase, .list)
        XCTAssertEqual(model.devices.map(\.name), ["Zen on MacBook Pro", "Firefox on Pixel"])
        XCTAssertEqual(AppDeviceKind.symbol(for: "desktop"), "laptopcomputer")
        XCTAssertEqual(AppDeviceKind.symbol(for: "mobile"), "iphone")
        XCTAssertEqual(AppDeviceKind.symbol(for: "tablet"), "ipad")
    }

    func testAnEmptyAccountSaysSo() async {
        let model = AppDeviceModel(provider: FakeSendTabProvider(), url: url, title: "Example")

        await model.start()

        XCTAssertEqual(model.phase, .empty)
    }

    func testAFailedListOffersRetry() async {
        let provider = FakeSendTabProvider(devicesError: AppSendError.server("offline"))
        let model = AppDeviceModel(provider: provider, url: url, title: "Example")

        await model.start()

        XCTAssertEqual(model.phase, .error)
        XCTAssertEqual(model.errorText, "offline")
    }

    func testSendShowsTheCheckmarkThenClosesOnce() async {
        let provider = FakeSendTabProvider(devices: [
            AppDevice(id: "mac", name: "Zen on MacBook Pro", type: "desktop", keysBlob: "a")
        ])
        let model = AppDeviceModel(
            provider: provider,
            url: url,
            title: "Example",
            closeDelay: .zero,
            sleep: { _ in }
        )
        var finished = 0
        model.onFinished = { finished += 1 }
        await model.start()

        await model.send(model.devices[0])

        XCTAssertEqual(model.phase, .sent)
        XCTAssertEqual(model.sentDeviceID, "mac")
        XCTAssertNil(model.sendingDeviceID)
        XCTAssertEqual(finished, 1)
    }

    func testAFailedSendKeepsTheListAndSaysWhy() async {
        let provider = FakeSendTabProvider(
            devices: [AppDevice(id: "mac", name: "Zen on MacBook Pro", type: "desktop", keysBlob: "a")],
            sendError: AppSendError.deviceNeedsReconnect
        )
        let model = AppDeviceModel(provider: provider, url: url, title: "Example", sleep: { _ in })
        await model.start()

        await model.send(model.devices[0])

        XCTAssertEqual(model.phase, .list)
        XCTAssertNil(model.sentDeviceID)
        XCTAssertEqual(model.failure, String(localized: "send_tab.needs_reconnect"))
    }

    func testOneSendPerTap() async {
        let provider = FakeSendTabProvider(
            devices: [AppDevice(id: "mac", name: "Zen on MacBook Pro", type: "desktop", keysBlob: "a")],
            sendDelay: .milliseconds(100)
        )
        let model = AppDeviceModel(provider: provider, url: url, title: "Example", sleep: { _ in })
        await model.start()
        let device = model.devices[0]

        // Both taps arrive before either send finishes: whichever claims the
        // row first, the other one is ignored.
        async let first: Void = model.send(device)
        async let second: Void = model.send(device)
        _ = await (first, second)

        let sent = await provider.sendCount
        XCTAssertEqual(sent, 1)
    }
}

/// A Send Tab service with scripted answers.
private actor FakeSendTabProvider: AppSendTabProviding {
    private let devicesAnswer: [AppDevice]
    private var inboxAnswer: [AppTab]
    private let devicesError: Error?
    private let receiveError: Error?
    private let sendError: Error?
    private let sendDelay: Duration
    private(set) var sendCount = 0

    init(
        devices: [AppDevice] = [],
        inbox: [AppTab] = [],
        devicesError: Error? = nil,
        receiveError: Error? = nil,
        sendError: Error? = nil,
        sendDelay: Duration = .zero
    ) {
        self.devicesAnswer = devices
        self.inboxAnswer = inbox
        self.devicesError = devicesError
        self.receiveError = receiveError
        self.sendError = sendError
        self.sendDelay = sendDelay
    }

    func registerIfNeeded() async throws {}

    func devices() async throws -> [AppDevice] {
        if let devicesError { throw devicesError }
        return devicesAnswer
    }

    func send(url: URL, title: String, to device: AppDevice) async throws {
        sendCount += 1
        if sendDelay > .zero { try? await Task.sleep(for: sendDelay) }
        if let sendError { throw sendError }
    }

    func receive() async throws {
        if let receiveError { throw receiveError }
    }

    func drainInbox() async -> [AppTab] {
        defer { inboxAnswer = [] }
        return inboxAnswer
    }

    func reset(session: String?) async {}
}
