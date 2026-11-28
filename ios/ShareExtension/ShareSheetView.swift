import SwiftUI
import UIKit

/// Share-extension chrome. Bootstrap, save and destination rules live in
/// `ShareModel`; URL extraction lives in `ShareItemLoader`.
struct ShareSheetView: View {
    let itemProviders: [NSItemProvider]
    let finish: () -> Void
    let cancel: () -> Void

    @Environment(\.colorScheme) private var scheme
    @State private var model: ShareModel
    /// The page is being sent to another device: the list takes the picker's
    /// place, and a successful send finishes the whole share.
    @State private var deviceModel: SendToDeviceModel?

    init(
        itemProviders: [NSItemProvider],
        pageTitle: String,
        finish: @escaping () -> Void,
        cancel: @escaping () -> Void
    ) {
        self.itemProviders = itemProviders
        self.finish = finish
        self.cancel = cancel
        _model = State(initialValue: ShareModel(
            session: LiveShareSession(),
            pageTitle: pageTitle,
            titleResolver: { _, url in await PageTitleLoader.fetchTitle(for: url) }
        ))
    }

    private var selectedSpace: ZenSpace? { model.selectedSpace }

    private var effectiveScheme: ColorScheme {
        if let isDark = selectedSpace?.theme?.isDarkTheme {
            return isDark ? .dark : .light
        }
        return scheme
    }

    var body: some View {
        Group {
            switch model.phase {
            case .loading:
                ProgressView()
                    .tint(Palette.coral(effectiveScheme))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .signedOut:
                status(
                    title: String(localized: "share.signed_out.title"),
                    detail: String(localized: "share.signed_out.detail"),
                    action: String(localized: "common.done"),
                    run: finish
                )
            case .failed:
                status(
                    title: String(localized: "share.failed.title"),
                    detail: model.error ?? "Unknown error",
                    action: String(localized: "common.done"),
                    run: finish
                )
            case .saved:
                status(
                    title: String(localized: "share.saved.title"),
                    detail: model.savedAsPinnedFallback
                        ? String(localized: "share.saved.fallback_pinned")
                        : String(localized: "share.saved.detail \(model.savedDestinationName)"),
                    systemImage: "checkmark",
                    action: nil,
                    run: {}
                )
            case .pick, .saving:
                if let deviceModel {
                    sendToDevice(deviceModel)
                } else {
                    picker
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .animation(.spring(response: 0.3, dampingFraction: 0.8), value: model.phase)
        .background(
            ZenSpaceGradientBackground(
                theme: selectedSpace?.theme,
                scheme: effectiveScheme,
                // TEST (dark-mode experiment): follow the system appearance.
                // Revert by deleting this argument.
                darkenDots: scheme == .dark
            )
            .ignoresSafeArea()
        )
        .onAppear { model.onFinished = finish }
        .onChange(of: model.phase) { _, newPhase in
            switch newPhase {
            case .saved:
                let generator = UINotificationFeedbackGenerator()
                generator.prepare()
                generator.notificationOccurred(.success)
            case .failed:
                let generator = UINotificationFeedbackGenerator()
                generator.prepare()
                generator.notificationOccurred(.error)
            default:
                break
            }
        }
        .task {
            async let warming: Void = model.bootstrap()
            if model.url == nil, let found = await ShareItemLoader.firstHTTPURL(from: itemProviders) {
                model.url = found
            }
            await model.resolveSharedTitle()
            await warming
        }
    }

    /// Fills the sheet whenever it fits; scrolls once the system text size
    /// makes it taller than the sheet, so Save and Cancel stay reachable.
    private var picker: some View {
        ViewThatFits(in: .vertical) {
            pickerContent
            ScrollView { pickerContent }
        }
    }

    private var pickerContent: some View {
        VStack(spacing: 0) {
            Spacer(minLength: 20)

            Favicon(urlString: model.url?.absoluteString ?? "", size: 72)
                .padding(.bottom, 18)

            Text(model.headlineTitle)
                .zenFont(22, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(effectiveScheme))
                .multilineTextAlignment(.center)
                .lineLimit(3)
                .padding(.horizontal, 28)

            if let urlText = model.url?.absoluteString {
                Text(urlText)
                    .zenFont(14, weight: .regular, design: .rounded)
                    .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.55))
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
                    .padding(.horizontal, 32)
                    .padding(.top, 6)
            }

            HStack(spacing: 10) {
                PinDestinationMenuButton(
                    destination: model.destination,
                    spaces: model.spaces,
                    scheme: effectiveScheme,
                    titleSize: 17,
                    allowsFolders: model.saveKind == .pinned,
                    isEnabled: model.phase != .saving,
                    inkColor: UIColor(Palette.ink(effectiveScheme)),
                    onSelect: { chosen in
                        model.selectDestination(chosen)
                    }
                )
                // The space icon's art sits inside its 24pt frame with a
                // transparent margin the system chevron does not have, so an
                // even pad reads a point heavier on the leading side. 17/18
                // keeps the white space either side of the pill equal.
                .padding(.leading, 17)
                .padding(.trailing, 18)
                .padding(.vertical, 11)
                .modifier(DomedFill(shape: Capsule(style: .continuous), scheme: effectiveScheme))
                .glassRimCapsule()
                .accessibilityLabel(Text("share.workspace"))

                if model.allowsNormalTabs {
                    // Keep the round button whole; the pill is the part that
                    // may have to truncate on a narrow sheet.
                    SaveKindMenuButton(
                        kind: model.saveKind,
                        scheme: effectiveScheme,
                        isEnabled: model.phase != .saving,
                        onSelect: { model.selectSaveKind($0) }
                    )
                    .layoutPriority(1)
                }
            }
            .padding(.top, 28)
            .padding(.horizontal, 24)
            // The write is already in flight; changing the target or the kind
            // now could only contradict what is being written.
            .opacity(model.phase == .saving ? 0.55 : 1)
            .allowsHitTesting(model.phase != .saving)

            Spacer()

            VStack(spacing: 14) {
                Button {
                    Task { await model.save() }
                } label: {
                    Group {
                        if model.phase == .saving {
                            ProgressView().tint(Palette.paper(effectiveScheme))
                        } else {
                            Text(LocalizedStringKey(model.saveKind == .normal ? "share.save_normal" : "share.save"))
                                .zenFont(17, weight: .semibold, design: .rounded)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                    .foregroundStyle(Palette.paper(effectiveScheme))
                    .modifier(DomedFill(shape: Capsule(), scheme: effectiveScheme, fill: model.canSave ? Palette.ink(effectiveScheme) : Palette.ink(effectiveScheme).opacity(0.28)))
                    .contentShape(Capsule())
                }
                .buttonStyle(LiquidPressButtonStyle())
                .disabled(!model.canSave)

                if model.url != nil {
                    sendToDeviceButton
                }

                Button(action: cancel) {
                    Text("common.cancel")
                        .zenFont(16, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.6))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 28)
        }
    }

    /// The second way out of the sheet, under the primary Pin: another of the
    /// account's devices takes the page. Outlined and calm, so Pin stays the
    /// obvious first choice.
    private var sendToDeviceButton: some View {
        Button {
            guard let url = model.url else { return }
            deviceModel = SendToDeviceModel(
                provider: SendTabProviders.current(),
                url: url,
                title: model.pageTitle
            )
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "laptopcomputer.and.iphone")
                    .font(.system(size: 16, weight: .semibold))
                Text("send_tab.title")
                    .zenFont(16, weight: .semibold, design: .rounded)
            }
            .foregroundStyle(Palette.ink(effectiveScheme))
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .background(
                Capsule(style: .continuous)
                    .strokeBorder(Palette.ink(effectiveScheme).opacity(0.28), lineWidth: 1)
            )
            .contentShape(Capsule())
        }
        .buttonStyle(PressedButtonStyle())
        .disabled(model.phase == .saving)
    }

    /// The device list with the share sheet's own chrome: back to Pin, the
    /// page being sent, and Cancel. A successful send finishes the share the
    /// way a successful pin does.
    private func sendToDevice(_ deviceModel: SendToDeviceModel) -> some View {
        VStack(spacing: 0) {
            HStack(alignment: .top, spacing: 12) {
                Button {
                    self.deviceModel = nil
                } label: {
                    Image(systemName: "chevron.backward")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(Palette.ink(effectiveScheme))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityLabel(Text("browser.back"))

                VStack(alignment: .leading, spacing: 2) {
                    Text("send_tab.title")
                        .zenFont(20, weight: .bold, design: .rounded)
                        .foregroundStyle(Palette.ink(effectiveScheme))
                    Text(verbatim: deviceModel.headline)
                        .zenFont(14, design: .rounded)
                        .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.6))
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.top, 10)
            }
            .padding(.leading, 8)
            .padding(.trailing, 20)
            .padding(.top, 20)

            SendToDeviceContent(model: deviceModel, inkScheme: effectiveScheme)

            Spacer(minLength: 16)

            Button(action: cancel) {
                Text("common.cancel")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.6))
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 10)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressedButtonStyle())
            .padding(.horizontal, 24)
            .padding(.bottom, 24)
        }
        .onAppear { deviceModel.onFinished = finish }
    }

    private func status(title: String, detail: String, systemImage: String? = nil, action: String?, run: @escaping () -> Void) -> some View {
        VStack(spacing: 12) {
            Spacer()
            if let systemImage {
                Image(systemName: systemImage)
                    .font(.system(size: 34, weight: .semibold))
                    .foregroundStyle(Palette.ink(effectiveScheme))
                    .padding(.bottom, 2)
                    .accessibilityHidden(true)
            }
            Text(title)
                .zenFont(22, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(effectiveScheme))
                .multilineTextAlignment(.center)
            Text(detail)
                .zenFont(16, weight: .regular, design: .rounded)
                .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.62))
                .multilineTextAlignment(.center)
                .padding(.horizontal, 28)
            if let action {
                Button(action: run) {
                    Text(action)
                        .zenFont(17, weight: .semibold, design: .rounded)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 16)
                        .foregroundStyle(Palette.paper(effectiveScheme))
                        .modifier(DomedFill(shape: Capsule(), scheme: effectiveScheme, fill: Palette.ink(effectiveScheme)))
                        .contentShape(Capsule())
                }
                .buttonStyle(LiquidPressButtonStyle())
                .padding(.horizontal, 24)
                .padding(.top, 8)
            }
            Spacer()
        }
    }
}
