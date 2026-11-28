import SwiftUI

/// iPhone in landscape: the browser's bottom chrome turns into one vertical
/// rail on the right edge, where the thumbs are and the page is short. Portrait
/// keeps the floating bar and dock; an iPad keeps them in every orientation.
enum MiniBrowserRailMetrics {
    /// The rail's column. The safe-area inset at the edge comes on top of this.
    static let width: CGFloat = 64
    /// A control's side, the dock's own button size.
    static let button: CGFloat = 44
    /// Air between two controls.
    static let spacing: CGFloat = 10
    /// Air above the first control, under the status bar.
    static let topInset: CGFloat = 12

    /// Air below the last control, above the home indicator.
    static func bottomInset(safeBottom: CGFloat) -> CGFloat {
        max(12, safeBottom + 6)
    }

    /// From the screen bottom to the page menu's bottom edge: level with the
    /// menu button, which sits above the tabs button.
    static func menuLift(safeBottom: CGFloat) -> CGFloat {
        bottomInset(safeBottom: safeBottom) + button + spacing + 6
    }
}

/// The browser's controls on a page, as one column on the right: the address,
/// the page's history and reload at the top, the page menu and the tabs at the
/// bottom. Upright glyphs, the same glass pills as the dock.
struct MiniBrowserPageRail: View {
    var model: MiniBrowserModel
    var page: OpenPage?
    var pages: OpenPagesStore
    var safeBottom: CGFloat
    var onBeginAddressEdit: () -> Void
    var onReturnToOpener: () -> Void
    var onOpenPages: () -> Void
    var onNewPage: () -> Void
    var onToggleMenu: () -> Void

    @Environment(\.colorScheme) private var scheme
    @Environment(\.browserInk) private var inkOverride
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// The app's ink, or the system's white on a private page.
    private var ink: Color { inkOverride ?? Palette.ink(scheme) }

    private var glyphSize: CGFloat { 18 }

    /// Back leads out of the page that a link opened, the same rule the bar's
    /// back arrow follows.
    private var canGoBack: Bool { model.canGoBack || page?.openerID != nil }

    var body: some View {
        VStack(spacing: MiniBrowserRailMetrics.spacing) {
            addressButton
            backButton
            if model.canGoForward {
                forwardButton
                    .transition(.opacity)
            }
            reloadButton

            Spacer(minLength: 0)

            menuButton
            tabsButton
        }
        .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: model.canGoForward)
        .padding(.top, MiniBrowserRailMetrics.topInset)
        .padding(.bottom, MiniBrowserRailMetrics.bottomInset(safeBottom: safeBottom))
        .frame(width: MiniBrowserRailMetrics.width)
        .frame(maxHeight: .infinity)
    }

    // MARK: - Top

    /// The page's favicon, or a magnifier on an empty page. Starts the address
    /// edit exactly like a tap on the portrait bar.
    private var addressButton: some View {
        Button(action: onBeginAddressEdit) {
            Group {
                if let url = model.effectiveURL, !model.pageHost.isEmpty {
                    Favicon(urlString: url.absoluteString, size: 20)
                } else {
                    Image(systemName: "magnifyingglass")
                        .font(.system(size: 17, weight: .semibold))
                        .foregroundStyle(ink.opacity(0.55))
                }
            }
            .frame(width: 22, height: 22)
            .frame(width: MiniBrowserRailMetrics.button, height: MiniBrowserRailMetrics.button)
            .contentShape(Capsule())
            .floatingGlassCapsule()
        }
        .buttonStyle(GlassPressStyle())
        .accessibilityLabel(Text(addressTitle))
    }

    private var backButton: some View {
        railButton(
            systemName: "chevron.backward",
            label: "browser.back",
            enabled: canGoBack
        ) {
            if model.canGoBack { model.goBack() } else { onReturnToOpener() }
        }
    }

    /// Only while it leads somewhere, as in the portrait bar.
    private var forwardButton: some View {
        railButton(systemName: "chevron.forward", label: "browser.forward", enabled: true) {
            model.goForward()
        }
    }

    private var reloadButton: some View {
        railButton(
            systemName: model.isLoading ? "xmark" : "arrow.clockwise",
            label: model.isLoading ? "browser.stop" : "browser.reload",
            enabled: true
        ) {
            if model.isLoading { model.stopLoading() } else { model.reload() }
        }
    }

    // MARK: - Bottom

    /// The page's menu, above the tabs so it stays under the thumb.
    private var menuButton: some View {
        railButton(
            systemName: "ellipsis",
            label: model.menuExpanded ? "browser.close_menu" : "browser.more",
            enabled: true
        ) {
            withAnimation(.spring(response: 0.24, dampingFraction: 0.82)) { onToggleMenu() }
        }
    }

    /// The open pages. A tap opens the tab switcher; a long press starts a new
    /// page, where the portrait plus sits.
    private var tabsButton: some View {
        let count = pages.pages.count
        return Menu {
            Button(action: onNewPage) {
                Label {
                    Text("browser.new_tab_menu")
                } icon: {
                    Image(systemName: "plus")
                }
            }
        } label: {
            PageCountBadge(count: count)
                .foregroundStyle(ink)
                .frame(width: MiniBrowserRailMetrics.button, height: MiniBrowserRailMetrics.button)
                .contentShape(Capsule())
                .floatingGlassCapsule()
        } primaryAction: {
            onOpenPages()
        }
        .accessibilityLabel(Text("browser.page_count \(count)"))
    }

    // MARK: - Pieces

    private func railButton(
        systemName: String,
        label: LocalizedStringKey,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: glyphSize, weight: .semibold))
                .foregroundStyle(ink.opacity(enabled ? 0.85 : 0.3))
                .frame(width: MiniBrowserRailMetrics.button, height: MiniBrowserRailMetrics.button)
                .contentShape(Capsule())
                .floatingGlassCapsule()
        }
        .buttonStyle(GlassPressStyle())
        .disabled(!enabled)
        .accessibilityLabel(Text(label))
    }

    /// What VoiceOver hears for the address control: the page's title, or the
    /// host, or the search prompt.
    private var addressTitle: String {
        let title = model.pageTitle.trimmingCharacters(in: .whitespacesAndNewlines)
        if !title.isEmpty { return title }
        let host = model.pageHost
        return host.isEmpty ? String(localized: "browser.search_placeholder") : host
    }
}

/// The rail over the tab switcher: the browser's own history, a new page, and
/// the way to the spaces, centred in the column.
struct MiniBrowserOverviewRail: View {
    var pages: OpenPagesStore
    var safeBottom: CGFloat
    var onOpenHistory: () -> Void
    var onNewPage: () -> Void
    var onCloseAll: () -> Void

    @Environment(\.colorScheme) private var scheme
    @Environment(\.browserInk) private var inkOverride
    @Environment(\.spacesDrawer) private var spacesDrawer
    /// The app's ink, or the system's white on a private page.
    private var ink: Color { inkOverride ?? Palette.ink(scheme) }

    private var glyphSize: CGFloat { 19 }

    var body: some View {
        VStack(spacing: MiniBrowserRailMetrics.spacing) {
            Spacer(minLength: 0)

            Button(action: onOpenHistory) {
                railGlyph("clock.arrow.circlepath", label: "history.title")
            }
            .buttonStyle(GlassPressStyle())
            .accessibilityLabel(Text("history.title"))

            newPageButton

            if spacesDrawer != nil {
                Button {
                    spacesDrawer?.open()
                } label: {
                    railGlyph("laptopcomputer", label: "Show spaces")
                }
                .buttonStyle(GlassPressStyle())
                .accessibilityLabel(Text("Show spaces"))
            }

            Spacer(minLength: 0)
        }
        .padding(.top, MiniBrowserRailMetrics.topInset)
        .padding(.bottom, MiniBrowserRailMetrics.bottomInset(safeBottom: safeBottom))
        .frame(width: MiniBrowserRailMetrics.width)
        .frame(maxHeight: .infinity)
    }

    /// A new page; a long press closes everything, as the dock's plus does.
    private var newPageButton: some View {
        Menu {
            Button(role: .destructive, action: onCloseAll) {
                Label {
                    Text("kept.close_all")
                } icon: {
                    Image(systemName: "xmark")
                }
            }
            .disabled(pages.pages.isEmpty)
        } label: {
            railGlyph("plus", label: "kept.new_page")
        } primaryAction: {
            onNewPage()
        }
        .accessibilityLabel(Text("kept.new_page"))
    }

    private func railGlyph(_ systemName: String, label: LocalizedStringKey) -> some View {
        Image(systemName: systemName)
            .font(.system(size: glyphSize, weight: .semibold))
            .foregroundStyle(ink)
            .frame(width: MiniBrowserRailMetrics.button, height: MiniBrowserRailMetrics.button)
            .contentShape(Capsule())
            .floatingGlassCapsule()
            .accessibilityLabel(Text(label))
    }
}
