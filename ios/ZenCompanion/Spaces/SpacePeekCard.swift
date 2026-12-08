import SwiftUI
import UIKit

/// How a peek card is leaving: back to the spaces, or on into the browser.
enum SpacePeekExit {
    case close
    case open
}

/// The dim behind a peek card, over the whole screen and under the browser
/// card, so the gaps beside the browser strip's rounded corners are dimmed
/// too. It fades with the card: both read the same show/exit state.
struct SpacePeekScrim: View {
    let shown: Bool
    let exit: SpacePeekExit?
    /// How dark the dim gets. A long-pressed link's page sinks further back
    /// than the spaces do, so the card reads as the one thing in front.
    var depth: Double = 0.35
    var onTap: () -> Void

    var body: some View {
        Color.black.opacity(depth)
            .opacity(shown && exit == nil ? 1 : 0)
            .ignoresSafeArea()
            .contentShape(Rectangle())
            // Before the card is revealed the dim still takes the tap: it must
            // not reach the tab underneath, and it must not close a card the
            // reader has not seen yet.
            .onTapGesture { if shown { onTap() } }
            .accessibilityHidden(true)
    }
}

/// A tab tapped inside a space, floating over the spaces as a card instead of
/// opening in the browser (with "Preview tabs from spaces" on), or a link long
/// pressed in a page, floating over the browser. From here the reader either
/// lets it go, leaving nothing behind, or opens it: a space's tab becomes a
/// real page and keeps its live web view, a link's preview is loaded into the
/// page the link was pressed in.
struct SpacePeekOverlay: View {
    /// The preview's model, alive in the browser store.
    let peek: MiniBrowserModel
    let scheme: ColorScheme
    /// "Open as page" for a space's tab, "Open here" for a link.
    let openLabel: LocalizedStringKey
    /// Where the finger held the link, in global coordinates. The card grows
    /// out of that point and shrinks back into it; nil grows from the centre.
    var anchor: CGPoint? = nil
    /// Opening grows the card over the whole screen instead of fading it:
    /// the page it shows is the page the browser then shows.
    var growsOnOpen = false
    /// What the card shows until its page has painted: the background of the
    /// page a link was pressed in, so the card starts as a piece of it.
    var placeholder: Color = Color(uiColor: .systemBackground)
    /// Shared with the scrim, so the two fade in and out together.
    @Binding var shown: Bool
    @Binding var exit: SpacePeekExit?
    /// Bumped to ask for the card's close animation (a tap on the scrim).
    var closeRequest: Int
    /// Lets the preview go; nothing stays.
    var onClose: () -> Void
    /// Opens the preview as a real page.
    var onOpen: () -> Void
    /// Opens a link's preview as a page of its own, beside the page it was
    /// pressed in. Nil for a space's tab, whose main button already does.
    var onOpenInNewPage: (() -> Void)? = nil

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    /// 0 where the card sat, 1 over the whole screen, while it opens.
    @State private var growth: CGFloat = 0

    var body: some View {
        GeometryReader { proxy in
            let width = proxy.size.width
            let height = proxy.size.height
            // The card keeps to the screen, 12 pt in on both sides.
            let cardWidth = max(0, width - 24)
            // Room for the controls under the card, part of one centred group.
            let cardHeight = max(0, height * 0.82 - 58)
            let groupHeight = cardHeight + 58
            // The press point in the card's own unit space, so scaling about
            // it keeps that point still: the card comes out of the link.
            let frame = proxy.frame(in: .global)
            let unitAnchor: UnitPoint? = anchor.flatMap { point in
                guard cardWidth > 0, groupHeight > 0 else { return nil }
                let originX = frame.minX + 12
                let originY = frame.minY + height / 2 - groupHeight / 2
                return UnitPoint(
                    x: (point.x - originX) / cardWidth,
                    y: (point.y - originY) / groupHeight
                )
            }

            // Grown open, the page fills the screen edge to edge, past the
            // safe area, and the controls row hangs below the bottom edge.
            // The page keeps the card's width the whole way, so it never
            // re-wraps: it only gets taller once, the moment opening starts,
            // and the growth scales it up from the card and uncovers it
            // downwards. The page underneath, laid out at the screen's width,
            // then dissolves in under it (see `LinkPeekLayer`).
            let grown = growsOnOpen && exit == .open
            let insets = proxy.safeAreaInsets
            let fullWidth = width + insets.leading + insets.trailing
            let fullHeight = height + insets.top + insets.bottom
            // How far the card's width has to grow to span the screen.
            let endScale = cardWidth > 0 ? fullWidth / cardWidth : 1
            let pageHeight = fullHeight / endScale
            let frameHeight = grown ? pageHeight + 58 : groupHeight
            let cardTop = height / 2 - groupHeight / 2
            let centerX = 12 + cardWidth / 2
            let centerY = grown ? cardTop + frameHeight / 2 : height / 2
            let t = grown ? growth : 1
            let scale = grown ? 1 + (endScale - 1) * t : 1
            let shiftX = grown ? -(12 + insets.leading) * t : 0
            let shiftY = grown ? -(cardTop + insets.top) * t : 0
            let revealHeight = grown
                ? cardHeight + (pageHeight - cardHeight) * t
                : frameHeight
            let revealCorner = grown ? 32 * (1 - t) : 0

            SpacePeekCard(
                peek: peek,
                scheme: scheme,
                openLabel: openLabel,
                anchor: unitAnchor,
                growsOnOpen: growsOnOpen,
                placeholder: placeholder,
                shown: $shown,
                exit: $exit,
                closeRequest: closeRequest,
                onClose: onClose,
                onOpen: onOpen,
                onOpenInNewPage: onOpenInNewPage
            )
            .frame(width: cardWidth, height: frameHeight)
            .mask(alignment: .top) {
                // At rest the mask reaches past the frame, so nothing is cut:
                // the glass buttons bounce outside it when the menu closes.
                // Only growing uncovers the page through the exact frame.
                RoundedRectangle(cornerRadius: revealCorner, style: .continuous)
                    .inset(by: grown ? 0 : -60)
                    .frame(height: revealHeight)
            }
            .scaleEffect(scale, anchor: .topLeading)
            .offset(x: shiftX, y: shiftY)
            .position(x: centerX, y: centerY)
            // The switch to the taller frame is not animated: it lands
            // exactly where the card was. Only `growth` moves it after.
            .animation(nil, value: grown)
            .onChange(of: grown) { _, isGrown in
                guard isGrown else {
                    growth = 0
                    return
                }
                withAnimation(reduceMotion ? .easeOut(duration: 0.2) : .spring(response: 0.38, dampingFraction: 0.9)) {
                    growth = 1
                }
            }
        }
    }
}

/// The link preview over the browser. The browser is a full-screen cover, so
/// it sits above the spaces and draws its own card, over the chrome too.
/// Renders nothing unless a link peek is up.
struct LinkPeekPresenter: View {
    let pages: OpenPagesStore
    let scheme: ColorScheme

    var body: some View {
        if let peek = pages.peek, case .link = pages.peekOrigin {
            LinkPeekLayer(peek: peek, pages: pages, scheme: scheme)
        }
    }
}

/// The card and scrim a long-pressed link floats in, with their own show/exit
/// state: the next preview starts from nothing.
private struct LinkPeekLayer: View {
    let peek: MiniBrowserModel
    let pages: OpenPagesStore
    let scheme: ColorScheme

    @State private var shown = false
    @State private var exit: SpacePeekExit?
    @State private var closeRequests = 0

    var body: some View {
        ZStack {
            SpacePeekScrim(shown: shown, exit: exit, depth: 0.6) {
                closeRequests += 1
            }

            SpacePeekOverlay(
                peek: peek,
                scheme: scheme,
                openLabel: "Open here",
                anchor: pages.peekAnchor,
                growsOnOpen: true,
                placeholder: openerBackground,
                shown: $shown,
                exit: $exit,
                closeRequest: closeRequests,
                onClose: { closePeek() },
                onOpen: { openPeek() },
                onOpenInNewPage: { openPeekInNewPage() }
            )
            .opacity(coverFading ? 0 : 1)
        }
    }

    /// The background of the page the link was pressed in.
    private var openerBackground: Color {
        if case .link(let opener) = pages.peekOrigin, let color = opener.themeColor {
            return color
        }
        return Color(uiColor: .systemBackground)
    }

    /// Fading the grown card off the page that now shows its link.
    @State private var coverFading = false

    /// The link takes over the page it was pressed in; no new page opens. The
    /// card grows over the screen while that page loads the link underneath,
    /// and lets go once the page shows it, so nothing seems to reload.
    private func openPeek() {
        // The browser's bar unfolds at once under its own fade (see
        // `MiniBrowserView`), not with the bar's spring.
        // Where the reader is in the preview, asked before anything moves:
        // the page opens there, not at the top.
        let preview = peek
        let anchor = Task { @MainActor in await preview.scrollAnchor() }
        var transaction = Transaction()
        transaction.disablesAnimations = true
        let opener = withTransaction(transaction) { pages.beginOpeningPeekInPlace() }
        guard let page = opener else {
            anchor.cancel()
            reset()
            return
        }
        let url = peek.pageURL
        Task { @MainActor in
            let handover = await anchor.value
            page.pendingScrollAnchor = handover
            // The card's growth first, then the page underneath, for a while.
            try? await Task.sleep(for: .milliseconds(380))
            let start = ContinuousClock.now
            while ContinuousClock.now - start < .milliseconds(1500) {
                let showsLink = PageTitle.sameDocument(page.currentURL, url)
                if page.pageError != nil
                    || (showsLink && (!page.isLoading || page.estimatedProgress > 0.7)) {
                    break
                }
                try? await Task.sleep(for: .milliseconds(16))
            }
            // The page takes the preview's spot before the card lets go, so
            // the dissolve shows no jump. A failed load has nothing to scroll.
            if page.pageError != nil {
                page.pendingScrollAnchor = nil
            } else if PageTitle.sameDocument(page.currentURL, url) {
                // A page that has already finished gets no later try.
                await page.applyPendingScrollAnchor(final: !page.isLoading)
            }
            // The handover belongs to this load only: never to a later page.
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(10))
                if page.pendingScrollAnchor == handover {
                    page.pendingScrollAnchor = nil
                }
            }
            // A short dissolve, so the grown card (the page as the card had
            // it) melts into the page as the screen lays it out.
            withAnimation(.easeInOut(duration: 0.22)) { coverFading = true }
            try? await Task.sleep(for: .milliseconds(220))
            pages.endPeek()
            reset()
        }
    }

    private func closePeek() {
        pages.endPeek()
        reset()
    }

    /// The preview becomes a tab of its own beside this one, with its live
    /// web view: nothing reloads and it stays where it was read to. The
    /// browser then slides over to it, as a swipe on the bar would.
    private func openPeekInNewPage() {
        pages.openPeekInNewTab()
        reset()
    }

    private func reset() {
        shown = false
        exit = nil
        coverFading = false
    }
}

/// The preview card itself: the page, with the two glass controls floating
/// under it. Drag their band down to close it, up to open it as a page; the
/// buttons do the same.
private struct SpacePeekCard: View {
    let peek: MiniBrowserModel
    let scheme: ColorScheme
    let openLabel: LocalizedStringKey
    /// The press point in the card's unit space, for a long-pressed link.
    let anchor: UnitPoint?
    /// Opening grows the card over the screen (see `SpacePeekOverlay`).
    let growsOnOpen: Bool
    /// What the card shows until its page has painted.
    let placeholder: Color
    @Binding var shown: Bool
    @Binding var exit: SpacePeekExit?
    var closeRequest: Int
    var onClose: () -> Void
    var onOpen: () -> Void
    var onOpenInNewPage: (() -> Void)?

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var dragY: CGFloat = 0
    /// The link handed to Send to Device, while its sheet is up.
    @State private var sendTarget: PeekSendTarget?
    @State private var bookmarkDraft: MiniBrowserModel.BookmarkDraft?

    /// The chrome's own round button size and glyph.
    private static let buttonSide: CGFloat = MiniBrowserChromeMetrics.dockHeight
    private static let glyphSize: CGFloat = 18
    private static let cornerRadius: CGFloat = 32

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: grown ? 0 : Self.cornerRadius, style: .continuous)
    }

    /// How settled the card is: grown in, and then only moved by the finger.
    /// A link's card starts small at the finger and grows out of it, so it
    /// reads as that link opening; closing shrinks it back towards it.
    private var scale: CGFloat {
        let fromLink = anchor != nil
        if exit == .close { return reduceMotion ? 1 : (fromLink ? 0.55 : 0.92) }
        if exit == .open { return reduceMotion || growsOnOpen ? 1 : 0.98 }
        guard shown else { return reduceMotion ? 1 : (fromLink ? 0.08 : 0.92) }
        return 1 - min(abs(dragY) / 2400, 0.04)
    }

    private var opacity: Double {
        if exit == .open, growsOnOpen { return 1 }
        return shown && exit == nil ? 1 : 0
    }

    /// Grown over the screen: the page is the screen, no corner or shadow.
    private var grown: Bool { exit == .open && growsOnOpen }

    /// The page's first content is on screen. `estimatedProgress` is the model's
    /// own signal, read live from WebKit; a page that finished without passing
    /// half counts too, and so does a failed load (its panel is not shown here,
    /// but the glass must go anyway).
    private var painted: Bool {
        peek.pageError != nil
            || peek.estimatedProgress > 0.5
            || (!peek.isLoading && peek.currentURL != nil)
    }

    var body: some View {
        VStack(spacing: 0) {
            // The page is the card: no bar above it, and nothing over it.
            // Until the page has painted, it stays hidden and the card wears
            // the chrome's glass instead of a white sheet, so a dark site never
            // flashes light on its way in.
            ZStack(alignment: .bottom) {
                if painted {
                    peek.themeColor ?? Color(uiColor: .systemBackground)
                }

                // Until the page has painted the card wears the background of
                // the page it came from, and the page then dissolves in over it.
                placeholder
                    .opacity(painted ? 0 : 1)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.35), value: painted)
                    .allowsHitTesting(false)

                MiniBrowserRepresentable(model: peek)
                    .opacity(painted ? 1 : 0)
                    .animation(reduceMotion ? nil : .easeInOut(duration: 0.35), value: painted)

                // What the page asked for on its own (an app to open, a popup
                // it tried) is answered here, inside the card, the way the
                // browser answers it above its chrome.
                if let notice = peek.actionNotice {
                    BrowserActionNoticeView(
                        notice: notice,
                        scheme: scheme,
                        onAction: { peek.runActionNotice(notice) },
                        onDismiss: { peek.dismissActionNotice() }
                    )
                    .padding(.horizontal, 16)
                    // The browser puts its action notice above the plain one;
                    // keep that order when both are up.
                    .padding(.bottom, peek.pinNotice == nil ? 16 : 72)
                    .zIndex(2)
                }

                // Plain notices (a tapped app link nothing can open) have no
                // chrome to sit above in here, so the card draws the browser's
                // toast itself. It auto-dismisses in the model as it always did.
                if let text = peek.pinNotice {
                    BrowserPlainNoticeView(
                        text: text,
                        symbol: peek.pinNoticeSymbol,
                        scheme: scheme
                    )
                    .padding(.horizontal, 16)
                    .padding(.bottom, 16)
                    .zIndex(1)
                }
            }
            .animation(.spring(response: 0.38, dampingFraction: 0.86), value: peek.actionNotice?.id)
            .animation(.spring(response: 0.38, dampingFraction: 0.86), value: peek.pinNotice)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .clipShape(shape)
            .shadow(color: .black.opacity(grown ? 0 : 0.35), radius: 30, y: 12)

            // The controls float under the card. Their band is the handle: a
            // drag down closes, a drag up opens. The buttons sit above it and
            // keep their own taps.
            ZStack {
                Color.clear
                    .frame(height: 60)
                    .contentShape(Rectangle())
                    // Beside the buttons the band is still outside the page:
                    // a tap there closes, like a tap on the scrim.
                    .onTapGesture { close() }
                    .gesture(handle)
                    .accessibilityHidden(true)

                // All at the trailing edge, side by side; close outermost.
                HStack(spacing: 12) {
                    Spacer(minLength: 0)

                    moreButton

                    glassButton(
                        systemImage: "arrow.up.left.and.arrow.down.right",
                        label: Text(openLabel)
                    ) {
                        openAsPage()
                    }

                    glassButton(systemImage: "xmark", label: Text("Close preview")) {
                        close()
                    }
                }
            }
            .frame(maxWidth: .infinity)
            .frame(height: 44)
            .padding(.top, 14)
            // Opening hands over to the browser's own bar: the card's
            // controls fade as the card grows.
            .opacity(grown ? 0 : 1)
        }
        .scaleEffect(scale, anchor: anchor ?? .center)
        .opacity(opacity)
        .offset(y: dragY)
        .accessibilityElement(children: .contain)
        .accessibilityAddTraits(.isModal)
        .accessibilityAction(.escape) { close() }
        .onChange(of: closeRequest) { _, _ in close() }
        // Nothing closes before the card is on screen: the tap it swallows is
        // the one that would otherwise hit the tab underneath, and the reader
        // must never lose a card they have not seen.
        // Most pages paint within a blink: the card waits for that, so it
        // comes in with the page already on it. Only a slow page shows the
        // glass card first, after `Self.revealWait`, and paints into it.
        .task {
            guard !shown else { return }
            // A long-pressed link answers the press at once: the card grows
            // out of the finger right away and the page dissolves in over the
            // fog once it has painted.
            if anchor != nil {
                reveal()
                return
            }
            let start = ContinuousClock.now
            while !painted, ContinuousClock.now - start < Self.revealWait {
                do {
                    try await Task.sleep(for: .milliseconds(16))
                } catch {
                    // Gone before it was revealed: nothing to show.
                    return
                }
            }
            guard !Task.isCancelled, !shown else { return }
            reveal()
        }
    }

    /// How long a peek may stay unseen while its page loads.
    private static let revealWait: Duration = .milliseconds(450)

    private func reveal() {
        if reduceMotion {
            withAnimation(.easeOut(duration: 0.2)) { shown = true }
        } else if anchor != nil {
            withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) { shown = true }
        } else {
            withAnimation(.spring(response: 0.4, dampingFraction: 0.82)) { shown = true }
        }
    }

    /// The mini browser's round glass control: `.floatingGlassCapsule()` on a
    /// square frame, painted with the app's ink. No colour of its own.
    private func glassLabel(systemImage: String) -> some View {
        Image(systemName: systemImage)
            .font(.system(size: Self.glyphSize, weight: .semibold))
            .foregroundStyle(Palette.ink(scheme))
            .frame(width: Self.buttonSide, height: Self.buttonSide)
            .contentShape(Capsule())
            .floatingGlassCapsule()
    }

    private func glassButton(
        systemImage: String,
        label: Text,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            glassLabel(systemImage: systemImage)
        }
        .buttonStyle(LiquidPressButtonStyle())
        .accessibilityLabel(label)
    }

    /// What to do with the link rather than how to show it: open it beside
    /// this page, keep it, send it on. The page's view tools (zoom, reader,
    /// translation) stay in the page's own menu.
    private var moreButton: some View {
        Menu {
            if let onOpenInNewPage {
                Button {
                    openInNewPage(onOpenInNewPage)
                } label: {
                    Label {
                        Text("browser.open_in_new_tab")
                    } icon: {
                        Image(systemName: "plus.square.on.square")
                    }
                }
                Divider()
            }

            if peek.canBookmarkPage {
                saveMenu
            }

            if let url = peek.effectiveURL,
               SendToDeviceMenu.isVisible(signedIn: peek.canSave, isPrivate: peek.isPrivate, url: url) {
                Button {
                    sendTarget = PeekSendTarget(url: url, title: peek.pageTitle)
                } label: {
                    Label {
                        Text("send_tab.title")
                    } icon: {
                        Image(systemName: "laptopcomputer.and.iphone")
                    }
                }
            }

            if let url = peek.pageURL ?? peek.initialURL {
                Divider()
                SwiftUI.ShareLink(item: url) {
                    Label {
                        Text("browser.share")
                    } icon: {
                        Image(systemName: "square.and.arrow.up")
                    }
                }
            }
        } label: {
            Image(systemName: "ellipsis")
                .font(.system(size: Self.glyphSize, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme))
                .frame(width: Self.buttonSide, height: Self.buttonSide)
                .contentShape(Capsule())
        }
        // The glass sits on the menu, not in its label, as on the dock's new
        // page button: the menu lifts and returns its label while it opens
        // and closes, and a glass label got a square backing in that flight.
        .floatingGlassCapsule()
        .accessibilityLabel(Text("More"))
        .sheet(item: $bookmarkDraft) { draft in
            BrowserBookmarkSheet(draft: draft, model: peek, scheme: scheme)
        }
        .sheet(item: $sendTarget) { target in
            SendToDeviceSheet(
                provider: SendTabProviders.current(),
                url: target.url,
                title: target.title
            ) {
                sendTarget = nil
            }
        }
    }

    /// The page menu's Save, for the link: its bookmark, and the custom
    /// essentials while the search shows them.
    private var saveMenu: some View {
        Menu {
            // The same sheet as a page's Save tile: place, title, ✓.
            if peek.canBookmarkPage {
                Button {
                    bookmarkDraft = peek.makeBookmarkDraft()
                } label: {
                    Label("bookmark.add", systemImage: peek.isBookmarked ? "bookmark.fill" : "bookmark")
                }
            }

            if offersAddToEssentials, let url = peek.pageURL {
                let store = SearchEssentialsStore.shared
                let added = store.containsCustom(url: url)
                let full = store.custom.count >= SearchEssentialsStore.customLimit
                Button {
                    if added {
                        store.removeCustom(url: url)
                    } else {
                        _ = store.addCustom(url: url, title: peek.pageTitle)
                    }
                    AppServices.haptics.selectionChanged()
                } label: {
                    Label(
                        added ? "essentials.remove" : "essentials.add_page",
                        systemImage: added ? "minus.square" : "plus.square"
                    )
                }
                .disabled(!added && full)
            }
        } label: {
            Label {
                Text("browser.save_short")
            } icon: {
                Image(systemName: peek.isBookmarked ? "bookmark.fill" : "bookmark")
            }
        }
    }

    /// The same rule as the page menu's Add to Essentials.
    private var offersAddToEssentials: Bool {
        guard let scheme = peek.pageURL?.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else { return false }
        return SearchEssentialsStore.shared.acceptsAdditions(signedIn: peek.canSave)
            && !peek.isPrivate
            && peek.pageError == nil
    }

    /// Fades the card away, then hands the preview over as a page of its own.
    private func openInNewPage(_ action: @escaping () -> Void) {
        guard exit == nil, shown else { return }
        Task { @MainActor in
            // The menu first folds back into its button. Fading the card
            // during that flight left the button bouncing on its own, so the
            // card waits for it and then goes with all its buttons at once.
            try? await Task.sleep(for: Self.menuFoldBack)
            guard exit == nil else { return }
            withAnimation(.easeOut(duration: reduceMotion ? 0.12 : 0.15)) { exit = .close }
            try? await Task.sleep(for: .milliseconds(reduceMotion ? 120 : 150))
            action()
        }
    }

    /// How long a closing menu takes to settle back into its button.
    private static let menuFoldBack: Duration = .milliseconds(420)

    // MARK: - Gestures

    /// Down closes, up opens; anything else springs back. A flick decides on
    /// its own once it is fast enough, the way the drawer's does.
    private var handle: some Gesture {
        DragGesture(minimumDistance: 8)
            .onChanged { value in
                guard exit == nil, shown else { return }
                dragY = min(max(value.translation.height, -140), 400)
            }
            .onEnded { value in
                guard exit == nil, shown else { return }
                let dy = value.translation.height
                let speed = value.velocity.height
                if dy > 120 || (dy > 0 && speed > 900) {
                    close()
                } else if -dy > 80 || (dy < 0 && speed < -900) {
                    openAsPage()
                } else {
                    withAnimation(reduceMotion ? nil : .spring(response: 0.32, dampingFraction: 0.8)) {
                        dragY = 0
                    }
                }
            }
    }

    // MARK: - Leaving

    private func close() {
        guard exit == nil, shown else { return }
        // Quick and decisive: the card starts moving at once and is gone fast.
        withAnimation(.easeOut(duration: 0.12)) { exit = .close }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(120))
            onClose()
        }
    }

    private func openAsPage() {
        guard exit == nil, shown else { return }
        if growsOnOpen {
            // The card becomes the page: it grows over the screen and the
            // overlay lets it go once the browser shows the same page.
            withAnimation(reduceMotion ? .easeOut(duration: 0.2) : .spring(response: 0.38, dampingFraction: 0.9)) {
                exit = .open
                dragY = 0
            }
            onOpen()
            return
        }
        withAnimation(.easeOut(duration: reduceMotion ? 0.12 : 0.15)) { exit = .open }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(reduceMotion ? 120 : 150))
            onOpen()
        }
    }
}

/// The link Send to Device is asked for from a preview.
private struct PeekSendTarget: Identifiable {
    let id = UUID()
    let url: URL
    let title: String
}
