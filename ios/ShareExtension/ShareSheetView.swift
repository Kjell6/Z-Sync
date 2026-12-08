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
                    .tint(Palette.coral(effectiveScheme))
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
                    action: String(localized: "common.done"),
                    run: finish,
                    secondary: model.offersBookmarks ? String(localized: "bookmark.add_to") : nil,
                    runSecondary: { model.startBookmark() },
                    secondaryEnabled: model.canBookmark
                )
            case .bookmarkSaving:
                ProgressView()
                    .tint(Palette.coral(effectiveScheme))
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
            Spacer(minLength: 20)

            pageHeader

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
                            ProgressView().tint(Palette.onInk(effectiveScheme))
                        } else {
                            Text(LocalizedStringKey(model.saveKind == .normal ? "share.save_normal" : "share.save"))
                                .zenFont(17, weight: .semibold, design: .rounded)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                    .foregroundStyle(Palette.onInk(effectiveScheme))
                    .modifier(DomedFill(shape: Capsule(), scheme: effectiveScheme, fill: model.canSave ? Palette.ink(effectiveScheme) : Palette.ink(effectiveScheme).opacity(0.28)))
                    .contentShape(Capsule())
                }
                .buttonStyle(LiquidPressButtonStyle())
                .disabled(!model.canSave)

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

    /// Bookmark mode: the Pin screen's page header, then where the bookmark
    /// goes, as a list on the sheet itself. Pin and Bookmark switch in the
    /// corner menu; the last one used is where the next share opens.
    private var bookmarkPicker: some View {
        VStack(spacing: 0) {
            // Clear of the corner menu, which shares this band.
            Color.clear.frame(height: 56)

            pageHeader

            if model.bookmarkSources.count > 1 {
                ShareBookmarkSourceChips(
                    sources: model.bookmarkSources,
                    selected: bookmarkDestination.source,
                    scheme: effectiveScheme,
                    onSelect: { source in
                        guard source != bookmarkDestination.source else { return }
                        model.selectBookmarkDestination(BookmarkDestination(source: source))
                    }
                )
                .padding(.top, 22)
            }

            ScrollView {
                ShareBookmarkPlaces(
                    destination: bookmarkDestination,
                    trees: model.bookmarkTrees,
                    scheme: effectiveScheme,
                    onSelect: { model.selectBookmarkDestination($0) }
                )
                .padding(.horizontal, 24)
            }
            .scrollBounceBehavior(.basedOnSize)
            .padding(.top, model.bookmarkSources.count > 1 ? 14 : 24)

            if let error = model.error {
                Text(error)
                    .zenFont(13, design: .rounded)
                    .foregroundStyle(Palette.ink(effectiveScheme).opacity(0.7))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 28)
                    .padding(.top, 8)
            }

            VStack(spacing: 14) {
                Button {
                    Task { await model.saveBookmark() }
                } label: {
                    Group {
                        if model.phase == .bookmarkSaving {
                            ProgressView().tint(Palette.onInk(effectiveScheme))
                        } else {
                            Text("bookmark.save_button")
                                .zenFont(17, weight: .semibold, design: .rounded)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 16)
                    .foregroundStyle(Palette.onInk(effectiveScheme))
                    .modifier(DomedFill(shape: Capsule(), scheme: effectiveScheme, fill: model.canSaveBookmark ? Palette.ink(effectiveScheme) : Palette.ink(effectiveScheme).opacity(0.28)))
                    .contentShape(Capsule())
                }
                .buttonStyle(LiquidPressButtonStyle())
                .disabled(!model.canSaveBookmark)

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
            .padding(.top, 12)
            .padding(.bottom, 28)
        }
        .disabled(model.phase == .bookmarkSaving)
        .overlay(alignment: .topTrailing) {
            moreActions
                .padding(.top, 20)
                .padding(.trailing, 24)
        }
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
                        .tint(Palette.coral(effectiveScheme))
                } else {
                    Text(model.headlineTitle)
                }
            }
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
        }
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
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Palette.ink(effectiveScheme))
                .frame(width: 40, height: 40)
                .modifier(DomedFill(shape: Circle(), scheme: effectiveScheme))
                .glassRimCapsule()
                .contentShape(Circle())
        }
        .disabled(model.phase == .saving || model.phase == .bookmarkSaving)
        .accessibilityLabel(Text("browser.more"))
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

            // The list alone scrolls once the sheet is short of room, so the
            // header (back and the page being sent) and Cancel stay put.
            ViewThatFits(in: .vertical) {
                SendToDeviceContent(model: deviceModel, inkScheme: effectiveScheme)
                ScrollView(.vertical) {
                    SendToDeviceContent(model: deviceModel, inkScheme: effectiveScheme)
                }
            }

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
                Button(action: run) {
                    Text(action)
                        .zenFont(17, weight: .semibold, design: .rounded)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 16)
                        .foregroundStyle(Palette.onInk(effectiveScheme))
                        .modifier(DomedFill(shape: Capsule(), scheme: effectiveScheme, fill: Palette.ink(effectiveScheme)))
                        .contentShape(Capsule())
                }
                .buttonStyle(LiquidPressButtonStyle())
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

// MARK: - Bookmark mode parts

/// Z-Sync or Zen, as two chips under the page: the chosen one filled with
/// the accent.
private struct ShareBookmarkSourceChips: View {
    let sources: [BookmarksSource]
    let selected: BookmarksSource
    let scheme: ColorScheme
    let onSelect: (BookmarksSource) -> Void

    var body: some View {
        HStack(spacing: 8) {
            ForEach(sources, id: \.self) { source in
                let on = source == selected
                Button {
                    onSelect(source)
                    UISelectionFeedbackGenerator().selectionChanged()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: BookmarkSourceIcon.symbol(source))
                            .font(.system(size: 13, weight: .semibold))
                        Text(BookmarkDestinationNames.shortTitle(source))
                            .zenFont(15, weight: on ? .semibold : .medium, design: .rounded)
                    }
                    .foregroundStyle(on ? Palette.onCoral(scheme) : Palette.ink(scheme))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .modifier(DomedFill(shape: Capsule(style: .continuous), scheme: scheme, fill: on ? Palette.coral(scheme) : nil))
                    .contentShape(Capsule())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityAddTraits(on ? .isSelected : [])
            }
        }
    }
}

/// Every place of the chosen source, on one glass card: the source's root,
/// then its folders indented by depth. The chosen one carries a checkmark.
private struct ShareBookmarkPlaces: View {
    let destination: BookmarkDestination
    let trees: [BookmarksSource: [BookmarkNode]]
    let scheme: ColorScheme
    let onSelect: (BookmarkDestination) -> Void

    var body: some View {
        let source = destination.source
        let folders = BookmarkDestinationNames.folders(in: trees[source] ?? [], source: source)
        VStack(spacing: 0) {
            row(
                title: String(localized: "bookmarks.title"),
                symbol: BookmarkSourceIcon.symbol(source),
                depth: 0,
                selected: destination.folderId == nil,
                isFirst: true
            ) {
                onSelect(BookmarkDestination(source: source))
            }
            ForEach(folders, id: \.id) { folder in
                row(
                    title: folder.name,
                    symbol: "folder",
                    depth: folder.depth + 1,
                    selected: destination.folderId == folder.id,
                    isFirst: false
                ) {
                    onSelect(BookmarkDestination(source: source, folderId: folder.id))
                }
            }
        }
        .modifier(DomedFill(shape: RoundedRectangle(cornerRadius: 22, style: .continuous), scheme: scheme))
    }

    private func row(
        title: String,
        symbol: String,
        depth: Int,
        selected: Bool,
        isFirst: Bool,
        select: @escaping () -> Void
    ) -> some View {
        Button {
            select()
            UISelectionFeedbackGenerator().selectionChanged()
        } label: {
            HStack(spacing: 12) {
                Image(systemName: symbol)
                    .font(.system(size: 15, weight: .medium))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.75))
                    .frame(width: 22)
                Text(title)
                    .zenFont(16, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(1)
                Spacer(minLength: 8)
                if selected {
                    Image(systemName: "checkmark")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundStyle(Palette.ink(scheme))
                }
            }
            .padding(.leading, 16 + CGFloat(depth) * 18)
            .padding(.trailing, 18)
            .frame(minHeight: 46)
            .overlay(alignment: .top) {
                if !isFirst {
                    Rectangle()
                        .fill(Palette.ink(scheme).opacity(0.1))
                        .frame(height: 0.5)
                        .padding(.leading, 16)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
