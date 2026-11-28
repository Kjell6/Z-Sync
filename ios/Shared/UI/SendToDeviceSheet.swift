import SwiftUI
import UIKit

/// State owner for the device list: loading, the list, an empty account, a
/// failed load, one send at a time, and the checkmark that closes the sheet a
/// moment later. Mirrors Android `SendToDeviceModel`, so both platforms say
/// and do the same thing.
@MainActor
@Observable
final class SendToDeviceModel {
    enum Phase: Equatable {
        case loading, list, empty, error, sending, sent
    }

    let url: URL
    let title: String

    private(set) var phase: Phase = .loading
    private(set) var devices: [SendTabDevice] = []
    /// The row a send is running for.
    private(set) var sendingDeviceID: String?
    /// The row that took the page and now shows the checkmark.
    private(set) var sentDeviceID: String?
    /// A failed send's line under the list.
    private(set) var failure: String?
    /// Why the list itself could not be read.
    private(set) var errorText: String?

    /// Called once the checkmark has been shown long enough; the sheet closes
    /// through it.
    var onFinished: (() -> Void)?

    private let provider: any SendTabProviding
    private let closeDelay: Duration
    private let sleep: (Duration) async -> Void
    private var started = false

    init(
        provider: any SendTabProviding,
        url: URL,
        title: String,
        closeDelay: Duration = .milliseconds(900),
        sleep: @escaping (Duration) async -> Void = { try? await Task.sleep(for: $0) }
    ) {
        self.provider = provider
        self.url = url
        self.title = title
        self.closeDelay = closeDelay
        self.sleep = sleep
    }

    /// The page's name for the sheet's subtitle.
    var headline: String {
        PageTitle.headline(title, url: url)
    }

    /// Starts the first load once, however often the view asks.
    func start() async {
        guard !started else { return }
        started = true
        await load()
    }

    func retry() async {
        await load()
    }

    func load() async {
        phase = .loading
        errorText = nil
        failure = nil
        sentDeviceID = nil
        sendingDeviceID = nil
        do {
            let list = try await provider.devices()
            devices = list
            phase = list.isEmpty ? .empty : .list
        } catch {
            devices = []
            errorText = Self.message(for: error)
            phase = .error
        }
    }

    /// One send per tap: taps are ignored while one is running or after it
    /// succeeded.
    func send(_ device: SendTabDevice) async {
        guard phase == .list, sendingDeviceID == nil, devices.contains(where: { $0.id == device.id }) else {
            return
        }
        sendingDeviceID = device.id
        failure = nil
        do {
            try await provider.send(url: url, title: title, to: device)
            guard sendingDeviceID == device.id else { return }
            sendingDeviceID = nil
            sentDeviceID = device.id
            phase = .sent
            await sleep(closeDelay)
            onFinished?()
        } catch {
            guard sendingDeviceID == device.id else { return }
            sendingDeviceID = nil
            failure = Self.message(for: error)
        }
    }

    /// The reader-facing line for an error. A device whose keys cannot be read
    /// gets the sentence the spec sets for it; everything else keeps the
    /// service's own wording, which is short and already in English.
    static func message(for error: Error) -> String {
        if let sendTab = error as? SendTabError {
            switch sendTab {
            case .deviceNeedsReconnect:
                return String(localized: "send_tab.needs_reconnect")
            case .notSignedIn, .noDevices, .invalidURL, .server:
                return sendTab.errorDescription ?? String(localized: "error.generic")
            }
        }
        return error.localizedDescription
    }
}

/// The device list, in a sheet over the page menu. Tapping a device sends the
/// page; its row shows the send, then a checkmark, and the sheet closes a
/// moment later.
struct SendToDeviceSheet: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.dismiss) private var dismiss
    @State private var model: SendToDeviceModel
    private let onSent: () -> Void

    init(
        provider: any SendTabProviding,
        url: URL,
        title: String,
        onSent: @escaping () -> Void
    ) {
        _model = State(initialValue: SendToDeviceModel(provider: provider, url: url, title: title))
        self.onSent = onSent
    }

    var body: some View {
        VStack(spacing: 0) {
            SendToDeviceHeader(
                scheme: scheme,
                headline: model.headline,
                onClose: { dismiss() }
            )
            SendToDeviceContent(model: model)
            Spacer(minLength: 0)
        }
        .padding(.top, 22)
        .padding(.bottom, 12)
        .background(Palette.background(scheme).ignoresSafeArea())
        .onAppear { model.onFinished = onSent }
    }
}

/// The sheet's title row: what is being sent, under the name of the action.
private struct SendToDeviceHeader: View {
    let scheme: ColorScheme
    let headline: String
    let onClose: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("send_tab.title")
                    .zenFont(20, weight: .bold, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
                Text(verbatim: headline)
                    .zenFont(14, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            Button(action: onClose) {
                Image(systemName: "xmark")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme))
                    .frame(width: 44, height: 44)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressedButtonStyle())
            .accessibilityLabel(Text("common.done"))
        }
        .padding(.leading, 20)
        .padding(.trailing, 8)
        .padding(.bottom, 4)
    }
}

/// The four states and the list, without the sheet chrome. The share
/// extension draws the same content inside its own screen.
struct SendToDeviceContent: View {
    @Environment(\.colorScheme) private var environmentScheme
    let model: SendToDeviceModel

    /// The scheme the list draws its ink in. A screen with a colour of its own
    /// (the share extension follows the space's theme) passes it; elsewhere the
    /// system's own appearance is right.
    var inkScheme: ColorScheme?

    private var scheme: ColorScheme { inkScheme ?? environmentScheme }

    var body: some View {
        Group {
            switch model.phase {
            case .loading:
                ProgressView()
                    .controlSize(.large)
                    .tint(Palette.coral(scheme))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 56)
            case .empty:
                SendToDeviceStatus(
                    title: "send_tab.empty",
                    detail: String(localized: "send_tab.empty_detail"),
                    scheme: scheme
                )
            case .error:
                SendToDeviceStatus(
                    title: "send_tab.error_title",
                    detail: model.errorText ?? String(localized: "error.generic"),
                    actionLabel: "send_tab.retry",
                    onAction: { Task { await model.retry() } },
                    scheme: scheme
                )
            case .list, .sending, .sent:
                list
            }
        }
        .task { await model.start() }
        .onChange(of: model.phase) { _, phase in
            guard phase == .sent else { return }
            let generator = UINotificationFeedbackGenerator()
            generator.prepare()
            generator.notificationOccurred(.success)
        }
    }

    private var list: some View {
        VStack(spacing: 12) {
            VStack(spacing: 0) {
                ForEach(Array(model.devices.enumerated()), id: \.element.id) { index, device in
                    SendToDeviceRow(
                        device: device,
                        sending: model.sendingDeviceID == device.id,
                        sent: model.sentDeviceID == device.id,
                        enabled: model.phase == .list,
                        scheme: scheme
                    ) {
                        Task { await model.send(device) }
                    }
                    if index < model.devices.count - 1 {
                        Rectangle()
                            .fill(Palette.ink(scheme).opacity(0.08))
                            .frame(height: 0.5)
                            .padding(.leading, 48)
                    }
                }
            }
            .padding(.horizontal, 14)
            .liftCard(scheme)

            if let failure = model.failure {
                Text(verbatim: failure)
                    .zenFont(14, design: .rounded)
                    .foregroundStyle(Color.red.opacity(0.9))
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, 24)
            }
        }
        .padding(.horizontal, 20)
        .padding(.top, 10)
    }
}

/// One device: its kind's glyph, its name, and what the tap is doing.
private struct SendToDeviceRow: View {
    let device: SendTabDevice
    let sending: Bool
    let sent: Bool
    let enabled: Bool
    let scheme: ColorScheme
    let onSelect: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 12) {
                Image(systemName: SendToDeviceKind.symbol(for: device.type))
                    .font(.system(size: 17, weight: .semibold))
                    .frame(width: 24)
                Text(verbatim: device.name)
                    .zenFont(16, weight: .medium, design: .rounded)
                    .lineLimit(1)
                    .truncationMode(.tail)
                Spacer(minLength: 8)
                if sending {
                    ProgressView()
                        .controlSize(.small)
                } else if sent {
                    Image(systemName: "checkmark")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundStyle(Palette.coral(scheme))
                }
            }
            .foregroundStyle(Palette.ink(scheme))
            .frame(minHeight: 48)
            .contentShape(Rectangle())
        }
        .buttonStyle(SendToDeviceRowStyle(reduceMotion: reduceMotion, ink: Palette.ink(scheme)))
        .disabled(!enabled)
        .accessibilityLabel(Text(sent ? "send_tab.sent" : device.name))
    }
}

/// Press feedback inside the card: a soft fill and a small dim, like the page
/// menu's rows.
private struct SendToDeviceRowStyle: ButtonStyle {
    let reduceMotion: Bool
    let ink: Color

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(configuration.isPressed ? ink.opacity(0.08) : Color.clear)
            .scaleEffect(!reduceMotion && configuration.isPressed ? 0.99 : 1)
            .opacity(configuration.isPressed ? 0.6 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.08), value: configuration.isPressed)
    }
}

/// Empty and error share one layout: a glyph, a title, a line, and an
/// optional way out of it.
private struct SendToDeviceStatus: View {
    let title: LocalizedStringKey
    let detail: String
    var actionLabel: LocalizedStringKey?
    var onAction: (() -> Void)?
    let scheme: ColorScheme

    var body: some View {
        VStack(spacing: 10) {
            Image(systemName: "laptopcomputer.and.iphone")
                .font(.system(size: 26, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                .padding(.bottom, 2)
            Text(title)
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
                .multilineTextAlignment(.center)
            Text(verbatim: detail)
                .zenFont(14, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                .multilineTextAlignment(.center)
            if let actionLabel, let onAction {
                Button(action: onAction) {
                    Text(actionLabel)
                        .zenFont(16, weight: .semibold, design: .rounded)
                        .foregroundStyle(Palette.onCoral(scheme))
                        .padding(.horizontal, 24)
                        .padding(.vertical, 12)
                        .background(Palette.ink(scheme), in: Capsule(style: .continuous))
                        .contentShape(Capsule())
                }
                .buttonStyle(PressedButtonStyle())
                .padding(.top, 8)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.horizontal, 28)
        .padding(.top, 24)
    }
}

/// Device kinds as the account reports them.
enum SendToDeviceKind {
    static func symbol(for type: String) -> String {
        let kind = type.lowercased()
        if kind.contains("tablet") { return "ipad" }
        if kind.contains("mobile") || kind.contains("phone") { return "iphone" }
        if kind.isEmpty { return "laptopcomputer.and.iphone" }
        return "laptopcomputer"
    }
}
