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
            case .notSignedIn, .noDevices, .invalidURL, .storage, .server:
                return sendTab.errorDescription ?? String(localized: "error.generic")
            }
        }
        return error.localizedDescription
    }
}

/// The device list, in a system sheet over the page menu. The sheet is the
/// system's own: a navigation bar with the action's name and a close button, a
/// standard grouped list of devices, and the system's empty and error views.
/// Tapping a device sends the page; its row shows the send, then a checkmark,
/// and the sheet closes a moment later.
struct SendToDeviceSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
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
        NavigationStack {
            content
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                // The settings sheet's ground behind every state, the empty
                // and error ones too, not the system's white.
                .background(Palette.groupedBackground(scheme).ignoresSafeArea())
                .navigationTitle("send_tab.title")
                .navigationBarTitleDisplayMode(.inline)
                .modifier(SendToDeviceSubtitle(headline: model.headline))
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        closeButton
                    }
                }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
        .onAppear { model.onFinished = onSent }
    }

    /// The system's close button where it exists; a plain word otherwise.
    @ViewBuilder
    private var closeButton: some View {
        if #available(iOS 26.0, *) {
            Button(role: .close) { dismiss() }
        } else {
            Button { dismiss() } label: {
                Text("common.cancel")
            }
        }
    }

    @ViewBuilder
    private var content: some View {
        Group {
            switch model.phase {
            case .loading:
                List {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .listRowBackground(Color.clear)
                }
                .listStyle(.insetGrouped)
                // The settings sheet's ground, not the system's grey.
                .scrollContentBackground(.hidden)
                .background(Palette.groupedBackground(scheme).ignoresSafeArea())
            case .empty:
                ContentUnavailableView {
                    Label {
                        Text("send_tab.empty")
                    } icon: {
                        Image(systemName: "laptopcomputer.and.iphone")
                    }
                } description: {
                    Text("send_tab.empty_detail")
                }
            case .error:
                ContentUnavailableView {
                    Label("send_tab.error_title", systemImage: "exclamationmark.triangle")
                } description: {
                    Text(verbatim: model.errorText ?? String(localized: "error.generic"))
                } actions: {
                    Button("send_tab.retry") {
                        Task { await model.retry() }
                    }
                }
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
        List {
            Section {
                ForEach(model.devices) { device in
                    row(device)
                }
            } header: {
                // The page's name sits under the title in the system's
                // subtitle where there is one; older systems say it here.
                if !SendToDeviceSubtitle.isAvailable {
                    Text(verbatim: model.headline)
                }
            } footer: {
                if let failure = model.failure {
                    Text(verbatim: failure)
                        .foregroundStyle(.red)
                }
            }
        }
        .listStyle(.insetGrouped)
        // The settings sheet's ground, not the system's grey.
        .scrollContentBackground(.hidden)
        .background(Palette.groupedBackground(scheme).ignoresSafeArea())
    }

    private func row(_ device: SendTabDevice) -> some View {
        let sending = model.sendingDeviceID == device.id
        let sent = model.sentDeviceID == device.id
        return Button {
            Task { await model.send(device) }
        } label: {
            HStack(spacing: 12) {
                Label {
                    Text(verbatim: device.name)
                        .lineLimit(1)
                        .truncationMode(.tail)
                        .foregroundStyle(.primary)
                } icon: {
                    Image(systemName: SendToDeviceKind.symbol(for: device.type))
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                if sending {
                    ProgressView()
                } else if sent {
                    Image(systemName: "checkmark")
                        .fontWeight(.semibold)
                        .foregroundStyle(Palette.accent(scheme))
                }
            }
        }
        .disabled(model.phase != .list)
        .accessibilityLabel(Text(sent ? String(localized: "send_tab.sent") : device.name))
    }
}

/// The page's title under the sheet's title, in the system's navigation
/// subtitle where the system has one.
private struct SendToDeviceSubtitle: ViewModifier {
    static var isAvailable: Bool {
        if #available(iOS 26.0, *) { return true }
        return false
    }

    let headline: String

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.navigationSubtitle(headline)
        } else {
            content
        }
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

    /// Each device its own row on the screen's ground: Liquid Glass on
    /// iOS 26, the lift tile before.
    private var list: some View {
        VStack(spacing: 12) {
            GlassRowGroup {
                VStack(spacing: 10) {
                    ForEach(model.devices) { device in
                        SendToDeviceRow(
                            device: device,
                            sending: model.sendingDeviceID == device.id,
                            sent: model.sentDeviceID == device.id,
                            enabled: model.phase == .list,
                            scheme: scheme
                        ) {
                            Task { await model.send(device) }
                        }
                    }
                }
            }

            if let failure = model.failure {
                Text(verbatim: failure)
                    .zenFont(14, design: .rounded)
                    .foregroundStyle(Color.red.opacity(0.9))
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(.horizontal, 24)
            }
        }
        .padding(.horizontal, 24)
    }
}

/// Lets neighbouring glass rows share one sampling pass on iOS 26.
private struct GlassRowGroup<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer(spacing: 10) { content }
        } else {
            content
        }
    }
}

/// A device row's ground: interactive Liquid Glass on iOS 26, the lift tile
/// with its rim before.
private struct GlassRowBackground: ViewModifier {
    let scheme: ColorScheme
    static let cornerRadius: CGFloat = 22

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.glassEffect(
                .regular.interactive(),
                in: .rect(cornerRadius: Self.cornerRadius, style: .continuous)
            )
        } else {
            content.liftCard(scheme, cornerRadius: Self.cornerRadius)
        }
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
                        .foregroundStyle(Palette.accent(scheme))
                }
            }
            .foregroundStyle(Palette.ink(scheme))
            .frame(minHeight: 56)
            .padding(.horizontal, 18)
            .modifier(GlassRowBackground(scheme: scheme))
            .contentShape(RoundedRectangle(cornerRadius: GlassRowBackground.cornerRadius, style: .continuous))
        }
        .buttonStyle(SendToDeviceRowStyle(reduceMotion: reduceMotion))
        .disabled(!enabled)
        .accessibilityLabel(Text(sent ? String(localized: "send_tab.sent") : device.name))
    }
}

/// Press feedback for a device row: a small settle and dim.
private struct SendToDeviceRowStyle: ButtonStyle {
    let reduceMotion: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            // The row's own glass answers the touch; this only settles it.
            .scaleEffect(!reduceMotion && configuration.isPressed ? 0.98 : 1)
            .opacity(configuration.isPressed ? 0.8 : 1)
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
                        .foregroundStyle(Palette.onAccent(scheme))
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

/// The way into the device list from a screen that already has one big action
/// of its own: a small round chip in the lift fill, in that screen's own ink.
/// The share sheet puts it in its top corner so Pin stays the only button.
struct SendToDeviceIconButton: View {
    let inkScheme: ColorScheme
    var isEnabled = true
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: "laptopcomputer.and.iphone")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Palette.ink(inkScheme))
                .frame(width: 40, height: 40)
                .modifier(DomedFill(shape: Circle(), scheme: inkScheme))
                .glassRimCapsule()
                .contentShape(Circle())
        }
        .buttonStyle(PressedButtonStyle())
        .disabled(!isEnabled)
        .accessibilityLabel(Text("send_tab.title"))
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
