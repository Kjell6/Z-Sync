import SwiftUI
import UIKit

/// Share-extension chrome. Bootstrap, save and destination rules live in
/// `ShareModel`; URL extraction lives in `ShareItemLoader`.
struct ShareSheetView: View {
    let itemProviders: [NSItemProvider]
    let finish: () -> Void
    let cancel: () -> Void

    @Environment(\.colorScheme) private var scheme
    @Environment(\.verticalSizeClass) private var verticalSizeClass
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

    /// An iPhone on its side: the page's icon sits right at the top there, so
    /// the Pin screen's pill goes to the corner opposite the menu.
    private var isShort: Bool { verticalSizeClass == .compact }

    /// The space whose colours fill the sheet: only while a tab is being
    /// pinned to a space that has a theme of its own. Everything else
    /// (bookmarks, sending, status) sits on the app's Nebelwald fog, the
    /// tab switcher's background.
    private var backgroundTheme: ZenSpaceTheme? {
        guard !model.isPickingBookmark, !model.bookmarkSaved, deviceModel == nil else { return nil }
        switch model.phase {
        case .pick, .saving, .saved: return selectedSpace?.theme
        default: return nil
        }
    }

    private var effectiveScheme: ColorScheme {
        if let isDark = backgroundTheme?.isDarkTheme {
            return isDark ? .dark : .light
        }
        return scheme
    }

    var body: some View {
        Group {
            if model.isPickingBookmark, model.phase != .saved {
                if let deviceModel {
                    sendToDevice(deviceModel)
                } else {
                    bookmarkPicker
                }
            } else {
            switch model.phase {
            case .loading:
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .signedOut:
                status(
                    title: String(localized: "share.signed_out.title"),
                    detail: String(localized: "share.signed_out.detail"),
                    action: String(localized: "common.done"),
                    run: finish,
                    // A Custom bookmark is the app's own: it needs no account.
                    secondary: model.offersBookmarks ? String(localized: "bookmark.add_to") : nil,
                    runSecondary: { model.startBookmark() },
                    secondaryEnabled: model.canBookmark
                )
            case .failed:
                // Local bookmark saving needs no spaces: keep it reachable
                // when the spaces refresh failed or came back empty. The
                // space-save error stays visible above it.
                status(
                    title: String(localized: "share.failed.title"),
                    detail: model.error ?? "Unknown error",
                    systemImage: "exclamationmark.triangle",
                    action: String(localized: "common.done"),
                    run: finish,
                    secondary: model.offersBookmarks ? String(localized: "bookmark.add_to") : nil,
                    runSecondary: { model.startBookmark() },
                    secondaryEnabled: model.canBookmark
                )
            case .bookmarkSaving:
                ProgressView()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            case .saved:
                if model.bookmarkSaved {
                    status(
                        title: String(localized: model.bookmarkAlreadySaved ? "bookmark.already" : "bookmark.saved"),
                        // An existing bookmark may sit in another folder: the
                        // requested destination would be a lie, so the title
                        // stands in for it.
                        detail: model.bookmarkAlreadySaved
                            ? model.headlineTitle
                            : model.savedBookmarkDestinationName,
                        systemImage: "checkmark",
                        action: nil,
                        run: {}
                    )
                } else {
                    status(
                        title: String(localized: "share.saved.title"),
                        detail: model.savedAsPinnedFallback
                            ? String(localized: "share.saved.fallback_pinned")
                            : String(localized: "share.saved.detail \(model.savedDestinationName)"),
                        systemImage: "checkmark",
                        action: nil,
                        run: {}
                    )
                }
            case .pick, .saving:
                if let deviceModel {
                    sendToDevice(deviceModel)
                } else {
                    picker
                }
            }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        // Glass and system controls read the sheet's own light or dark, the
        // space's, not the phone's.
        .environment(\.colorScheme, effectiveScheme)
        .animation(.spring(response: 0.3, dampingFraction: 0.8), value: model.phase)
        .background {
            ZStack {
                NebelwaldBackground()
                    .environment(\.colorScheme, scheme)
                if let backgroundTheme {
                    ZenSpaceGradientBackground(
                        theme: backgroundTheme,
                        scheme: effectiveScheme,
                        // TEST (dark-mode experiment): follow the system appearance.
                        // Revert by deleting this argument.
                        darkenDots: scheme == .dark
                    )
                    .transition(.opacity)
                }
            }
            .animation(.easeInOut(duration: 0.3), value: backgroundTheme != nil)
            .ignoresSafeArea()
        }
        .onAppear { model.onFinished = finish }
        .onChange(of: model.headlineTitle) { _, _ in model.followResolvedTitle() }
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
            model.restoreLastMode()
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
        .overlay(alignment: isShort ? .topLeading : .top) {
            savedPill
                .padding(.top, 20)
                .padding(.leading, isShort ? 24 : 0)
        }
        // The actions menu has its own corner, out of Pin's way.
        .overlay(alignment: .topTrailing) {
            if model.url != nil {
                moreActions
                    .padding(.top, 20)
                    .padding(.trailing, 24)
            }
        }
    }

    private var pickerContent: some View {
        VStack(spacing: 0) {
            // With large text there may be no room to spare: the pill then
            // keeps a line of its own.
            Spacer(minLength: model.alreadySaved == nil || isShort ? 20 : 20 + Self.cornerButtonSide + 12)

            pageHeader

            HStack(spacing: 10) {
                if model.allowsNormalTabs {
                    // Keep the round button whole; the pill is the part that
                    // may have to truncate on a narrow sheet.
                    SaveKindMenuButton(
                        kind: model.saveKind,
                        scheme: effectiveScheme,
                        style: .glass,
                        isEnabled: model.phase != .saving,
                        onSelect: { model.selectSaveKind($0) }
                    )
                    .layoutPriority(1)
                }

                PinDestinationMenuButton(
                    destination: model.destination,
                    spaces: model.spaces,
                    scheme: effectiveScheme,
                    titleSize: 17,
                    allowsFolders: model.saveKind == .pinned,
                    isEnabled: model.phase != .saving,
                    inkColor: UIColor(Palette.ink(effectiveScheme)),
                    glass: true,
                    onSelect: { chosen in
                        model.selectDestination(chosen)
                    }
                )
                .modifier(LegacyPillChrome(scheme: effectiveScheme))
                .accessibilityLabel(Text("share.workspace"))
            }
            .padding(.top, 28)
            .padding(.horizontal, 24)
            // The write is already in flight; changing the target or the kind
            // now could only contradict what is being written.
            .opacity(model.phase == .saving ? 0.55 : 1)
            .allowsHitTesting(model.phase != .saving)

            Spacer()

            VStack(spacing: 6) {
                ProminentGlassButton(
                    title: Text(LocalizedStringKey(model.saveKind == .normal ? "share.save_normal" : "share.save")),
                    isWorking: model.phase == .saving,
                    isEnabled: model.canSave,
                    scheme: effectiveScheme,
                    action: { Task { await model.save() } }
                )
                cancelButton
            }
            .padding(.horizontal, 24)
            .padding(.bottom, Self.bottomInset)
        }
    }

    /// Says that the chosen space or bookmark source has this link already.
    /// On the corner menu's line, where nothing else is, so it moves nothing
    /// when it comes or goes.
    private var savedPill: some View {
        ZStack {
            if let saved = model.alreadySaved {
                SavedPill(saved: saved, scheme: effectiveScheme)
                    // Clear of the menu on the one side, and even on the other.
                    .padding(.horizontal, isShort ? 0 : 24 + Self.cornerButtonSide + 8)
                    .transition(.opacity.combined(with: .scale(scale: 0.92)))
            }
        }
        .frame(height: Self.cornerButtonSide)
        .animation(.spring(response: 0.3, dampingFraction: 0.85), value: model.alreadySaved)
    }

    /// Room under Cancel. The sheet already ends above the home indicator,
    /// so a small gap keeps the actions low, where the thumb is.
    private static let bottomInset: CGFloat = 6

    /// The corner buttons (the menu, Back) at the tab switcher's toolbar
    /// size: its round Settings button, 48pt with an 18pt glyph.
    private static let cornerButtonSide: CGFloat = 48

    private var cancelButton: some View {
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

    /// Bookmark mode: the Pin screen's page header, then the sources and the
    /// folders as the browser's bookmark sheet shows them. The whole page
    /// scrolls; the corner menu stays on top and Save and Cancel stay at the
    /// bottom. Pin and Bookmark switch in the corner menu; the last one used
    /// is where the next share opens.
    private var bookmarkPicker: some View {
        ScrollView(.vertical) {
            VStack(spacing: 0) {
                pageHeader

                if model.bookmarkSources.count > 1 {
                    BookmarkSourceSwitcher(
                        sources: model.bookmarkSources,
                        selected: bookmarkDestination.source,
                        scheme: effectiveScheme,
                        centered: true,
                        onSelect: { model.selectBookmarkDestination(BookmarkDestination(source: $0)) }
                    )
                    .padding(.horizontal, 24)
                    .padding(.top, 24)
                }

                BookmarkFolderPicker(
                    destination: bookmarkDestination,
                    trees: model.bookmarkTrees,
                    scheme: effectiveScheme,
                    onSelect: { model.selectBookmarkDestination($0) }
                )
                .padding(.horizontal, 24)
                .padding(.top, model.bookmarkSources.count > 1 ? 16 : 26)
            }
            .padding(.bottom, 20)
        }
        .scrollIndicators(.hidden)
        .scrollBounceBehavior(.basedOnSize)
        .edgeBar(.top) {
            HStack {
                Spacer()
                moreActions
            }
            .overlay { savedPill }
            .padding(.top, 20)
            .padding(.horizontal, 24)
            .padding(.bottom, 8)
        }
        .edgeBar(.bottom) {
            VStack(spacing: 6) {
                // Right above Save, so a failed save shows however far the
                // folders are scrolled.
                if let error = model.error {
                    Text(error)
                        .zenFont(13, design: .rounded)
                        .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.7))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 4)
                }
                ProminentGlassButton(
                    title: Text("bookmark.save_button"),
                    isWorking: model.phase == .bookmarkSaving,
                    isEnabled: model.canSaveBookmark,
                    scheme: effectiveScheme,
                    action: { Task { await model.saveBookmark() } }
                )
                cancelButton
            }
            .padding(.horizontal, 24)
            .padding(.top, 12)
            .padding(.bottom, Self.bottomInset)
        }
        .disabled(model.phase == .bookmarkSaving)
        .tint(Palette.accent(effectiveScheme))
    }

    private var bookmarkDestination: BookmarkDestination {
        model.bookmarkDestination ?? BookmarkDestination(source: model.bookmarkSources.first ?? .local)
    }

    private var pageHeader: some View {
        VStack(spacing: 0) {
            Favicon(urlString: model.url?.absoluteString ?? "", size: 72)
                .padding(.bottom, 18)

            Group {
                if model.isPickingBookmark {
                    // A bookmark keeps the name it is saved under: the
                    // title is the field, in the header's own type.
                    TextField(String(localized: "bookmarks.rename_placeholder"), text: $model.bookmarkTitle, axis: .vertical)
                        .submitLabel(.done)
                        .tint(Palette.accent(effectiveScheme))
                } else {
                    Text(model.headlineTitle)
                }
            }
            .zenFont(22, weight: .semibold, design: .rounded)
            .foregroundStyle(Palette.ink(effectiveScheme))
            .multilineTextAlignment(.center)
            .lineLimit(3)
            .padding(.horizontal, 28)

            // A page without a title already shows its site as the title.
            if let url = model.url,
               model.isPickingBookmark || !Self.titleIsSite(model.headlineTitle, url) {
                // The site, not the address: one quiet line the title leads,
                // however long the path behind it is.
                Text(verbatim: Self.siteName(url))
                    .zenFont(15, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.5))
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .padding(.horizontal, 32)
                    .padding(.top, 6)
                    .accessibilityLabel(Text(verbatim: url.absoluteString))
            }
        }
    }

    /// The host in lower case without "www.", or the whole address when
    /// there is none.
    static func siteName(_ url: URL) -> String {
        guard let host = url.host()?.lowercased(), !host.isEmpty else { return url.absoluteString }
        return host.hasPrefix("www.") ? String(host.dropFirst(4)) : host
    }

    static func titleIsSite(_ title: String, _ url: URL) -> Bool {
        let bare = title.lowercased().hasPrefix("www.") ? String(title.dropFirst(4)) : title
        return bare.caseInsensitiveCompare(siteName(url)) == .orderedSame
    }

    /// The sheet's corner chip: one menu for what it can do besides a save.
    /// "Add to Bookmarks" always, "Send to Device" where a tab may go. Small
    /// and round, filled like the destination pill.
    private var moreActions: some View {
        Menu {
            if model.isPickingBookmark {
                if model.bookmarkPickerReturnsToSpaces {
                    Button {
                        model.cancelBookmark()
                    } label: {
                        Label("share.save", systemImage: "pin")
                    }
                }
            } else if model.offersBookmarks {
                Button {
                    model.startBookmark()
                } label: {
                    Label("bookmark.add_to", systemImage: "bookmark")
                }
                .disabled(!model.canBookmark)
            }

            Button {
                guard let url = model.url else { return }
                deviceModel = SendToDeviceModel(
                    provider: SendTabProviders.current(),
                    url: url,
                    title: model.pageTitle
                )
            } label: {
                Label("send_tab.title", systemImage: "laptopcomputer.and.iphone")
            }
            .disabled(model.phase == .saving || model.phase == .bookmarkSaving)
        } label: {
            Image(systemName: "ellipsis")
                .font(.system(size: 18, weight: .semibold))
                .foregroundStyle(Palette.ink(effectiveScheme))
                .frame(width: Self.cornerButtonSide, height: Self.cornerButtonSide)
                .modifier(GlassCircle(scheme: effectiveScheme))
                .contentShape(Circle())
        }
        .disabled(model.phase == .saving || model.phase == .bookmarkSaving)
        .accessibilityLabel(Text("browser.more"))
    }

    /// The device list in the share sheet's own chrome: the glass back
    /// button where the menu chip sits, the page being sent as the header,
    /// the devices as glass rows, and Cancel where the save actions are. A
    /// successful send finishes the share the way a successful pin does.
    private func sendToDevice(_ deviceModel: SendToDeviceModel) -> some View {
        VStack(spacing: 0) {
            HStack {
                Button {
                    self.deviceModel = nil
                } label: {
                    Image(systemName: "chevron.backward")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(Palette.ink(effectiveScheme))
                        .frame(width: Self.cornerButtonSide, height: Self.cornerButtonSide)
                        .modifier(GlassCircle(scheme: effectiveScheme))
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("browser.back"))
                Spacer()
            }
            .padding(.top, 20)
            .padding(.horizontal, 24)

            VStack(spacing: 0) {
                Favicon(urlString: deviceModel.url.absoluteString, size: 52)
                    .padding(.bottom, 14)
                Text("send_tab.title")
                    .zenFont(22, weight: .semibold, design: .rounded)
                    .foregroundStyle(Palette.ink(effectiveScheme))
                Text(verbatim: deviceModel.headline)
                    .zenFont(15, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.5))
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .padding(.horizontal, 32)
                    .padding(.top, 4)
            }
            .multilineTextAlignment(.center)
            .padding(.bottom, 22)

            // The list alone scrolls once the sheet is short of room, so the
            // header (back and the page being sent) and Cancel stay put.
            ViewThatFits(in: .vertical) {
                SendToDeviceContent(model: deviceModel, inkScheme: effectiveScheme)
                ScrollView(.vertical) {
                    SendToDeviceContent(model: deviceModel, inkScheme: effectiveScheme)
                }
                .scrollIndicators(.hidden)
            }

            Spacer(minLength: 16)

            cancelButton
                .padding(.horizontal, 24)
                .padding(.bottom, Self.bottomInset)
        }
        .onAppear { deviceModel.onFinished = finish }
    }

    private func status(
        title: String,
        detail: String,
        systemImage: String? = nil,
        action: String?,
        run: @escaping () -> Void,
        /// A quieter second action under the main one, such as Add to Bookmarks.
        secondary: String? = nil,
        runSecondary: @escaping () -> Void = {},
        secondaryEnabled: Bool = true
    ) -> some View {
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
                ProminentGlassButton(
                    title: Text(verbatim: action),
                    isWorking: false,
                    isEnabled: true,
                    scheme: effectiveScheme,
                    action: run
                )
                .padding(.horizontal, 24)
                .padding(.top, 8)
            }
            if let secondary {
                Button(action: runSecondary) {
                    Text(secondary)
                        .zenFont(16, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.7))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 10)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .disabled(!secondaryEnabled)
                .padding(.horizontal, 24)
            }
            Spacer()
        }
    }
}

// MARK: - Parts

/// The sheet's main action, full width: a prominent Liquid Glass button in
/// the ink colour on iOS 26, the domed ink pill before.
private struct ProminentGlassButton: View {
    let title: Text
    let isWorking: Bool
    let isEnabled: Bool
    let scheme: ColorScheme
    let action: () -> Void

    var body: some View {
        if #available(iOS 26.0, *) {
            Button(action: action) {
                label
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                    .foregroundStyle(Palette.onInk(scheme))
            }
            .buttonStyle(.glassProminent)
            .buttonBorderShape(.capsule)
            .controlSize(.large)
            .tint(Palette.ink(scheme))
            .disabled(!isEnabled)
        } else {
            Button(action: action) {
                label
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                    .foregroundStyle(Palette.onInk(scheme))
                    .modifier(DomedFill(
                        shape: Capsule(),
                        scheme: scheme,
                        fill: isEnabled ? Palette.ink(scheme) : Palette.ink(scheme).opacity(0.28)
                    ))
                    .contentShape(Capsule())
            }
            .buttonStyle(LiquidPressButtonStyle())
            .disabled(!isEnabled)
        }
    }

    @ViewBuilder
    private var label: some View {
        if isWorking {
            ProgressView().tint(Palette.onInk(scheme))
        } else {
            title
                .zenFont(17, weight: .semibold, design: .rounded)
        }
    }
}

/// "Already pinned" and its kin: a note in a glass capsule, not a button.
private struct SavedPill: View {
    let saved: SavedPage
    let scheme: ColorScheme

    var body: some View {
        HStack(spacing: 6) {
            Image(systemName: symbol)
                .font(.system(size: 13, weight: .semibold))
                .accessibilityHidden(true)
            Text(title)
                .zenFont(15, weight: .semibold, design: .rounded)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
        }
        .foregroundStyle(Palette.ink(scheme))
        .padding(.horizontal, 14)
        .padding(.vertical, 9)
        .modifier(GlassPill(scheme: scheme))
        .accessibilityElement(children: .combine)
        .onAppear { announce() }
        .onChange(of: saved) { announce() }
    }

    private var symbol: String {
        switch saved {
        case .pinned: return "pin.fill"
        case .essential: return "star.fill"
        case .bookmarked: return "bookmark.fill"
        }
    }

    private var title: String {
        switch saved {
        case .pinned: return String(localized: "share.already_pinned")
        case .essential: return String(localized: "share.already_essential")
        case .bookmarked: return String(localized: "bookmark.already")
        }
    }

    /// It can come in after the sheet opened, or with another space.
    private func announce() {
        AccessibilityNotification.Announcement(title).post()
    }
}

/// `GlassCircle` for the pill, which is not there to be pressed.
private struct GlassPill: ViewModifier {
    let scheme: ColorScheme

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.glassEffect(.regular, in: .capsule)
        } else {
            content
                .modifier(DomedFill(shape: Capsule(), scheme: scheme))
                .glassRimCapsule()
        }
    }
}

/// Before iOS 26 the destination button is a bare title: the sheet draws
/// the domed pill around it. On iOS 26 the button is its own glass capsule.
private struct LegacyPillChrome: ViewModifier {
    let scheme: ColorScheme

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content
        } else {
            content
                // The space icon's art sits inside its 24pt frame with a
                // transparent margin the system chevron does not have, so an
                // even pad reads a point heavier on the leading side. 17/18
                // keeps the white space either side of the pill equal.
                .padding(.leading, 17)
                .padding(.trailing, 18)
                .padding(.vertical, 11)
                .modifier(DomedFill(shape: Capsule(style: .continuous), scheme: scheme))
                .glassRimCapsule()
        }
    }
}

/// Liquid Glass on iOS 26; the domed fill with its rim before.
private struct GlassCircle: ViewModifier {
    let scheme: ColorScheme

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.glassEffect(.regular.interactive(), in: .circle)
        } else {
            content
                .modifier(DomedFill(shape: Circle(), scheme: scheme))
                .glassRimCapsule()
        }
    }
}

private extension View {
    /// A bar the scroll content passes under: the system's soft scroll edge
    /// on iOS 26, a plain inset before.
    @ViewBuilder
    func edgeBar<Bar: View>(_ edge: VerticalEdge, @ViewBuilder content: () -> Bar) -> some View {
        if #available(iOS 26.0, *) {
            safeAreaBar(edge: edge) { content() }
        } else {
            safeAreaInset(edge: edge) { content() }
        }
    }
}
