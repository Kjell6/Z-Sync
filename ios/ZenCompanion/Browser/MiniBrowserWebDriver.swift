import CryptoKit
import SwiftUI
import WebKit

/// Website data for private pages: every private page has a store of its own,
/// so nothing it signs into reaches another page, private or not. A popup a
/// page opens shares its store, or a sign-in in the popup would never reach
/// the page that asked for it. A store stays with its page through a restart
/// and is deleted once the page has closed.
@MainActor
enum PrivateBrowsing {
    private static var stores: [UUID: WKWebsiteDataStore] = [:]
    /// The stores of the private pages read back as the app started.
    private static var stayed: Set<UUID> = []
    private static var leftoversChecked = false

    static func dataStore(_ id: UUID) -> WKWebsiteDataStore {
        if let store = stores[id] { return store }
        let fresh = WKWebsiteDataStore(forIdentifier: id)
        stores[id] = fresh
        // Not before WebKit is up: asked at launch, it crashes. A moment
        // later the page's web view exists.
        if !leftoversChecked {
            leftoversChecked = true
            Task { @MainActor in discardLeftovers() }
        }
        return fresh
    }

    /// The pages were read back as the app starts: their stores keep their sign-ins.
    static func startUp(keeping ids: Set<UUID>) {
        stayed = ids
    }

    /// A store is still held for a page, or for a preview sharing it. Its data
    /// is only gone once nothing holds it.
    static func holds(_ id: UUID) -> Bool {
        stores[id] != nil
    }

    /// No open page uses the store any more: everything in it goes.
    static func discard(_ id: UUID) {
        stayed.remove(id)
        let store = stores.removeValue(forKey: id) ?? WKWebsiteDataStore(forIdentifier: id)
        store.removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast) {
            Task { @MainActor in
                // The web view may still be on its way out; the store itself
                // goes once it has. Should it still be held, the next start
                // finds it without a page and removes it then.
                try? await Task.sleep(for: .seconds(2))
                guard stores[id] == nil else { return }
                WKWebsiteDataStore.remove(forIdentifier: id) { _ in }
            }
        }
    }

    /// Stores an earlier run left behind without a page go. The browser keeps
    /// no other stores of its own, so every one but the pages' is a leftover.
    private static func discardLeftovers() {
        WKWebsiteDataStore.fetchAllDataStoreIdentifiers { ids in
            Task { @MainActor in
                for id in ids where !stayed.contains(id) && stores[id] == nil {
                    WKWebsiteDataStore.remove(forIdentifier: id) { _ in }
                }
            }
        }
    }
}

/// The image actions WebKit puts in its own menu for a link that wraps an
/// image ("Save to Photos", "Copy Subject", "Show Text", "Look Up Image").
/// The previews-off link menu takes the place of that menu, so it keeps these
/// alongside its own, and nothing else: the link actions would only repeat
/// "Open in New Tab", "Copy Link" and "Share". Matched by identifier, never
/// by title, so the menu reads the same whatever the phone's language; the
/// raw values are WebKit's (`_WKElementAction.mm`).
enum BrowserImageMenuActions {
    static let identifiers: Set<String> = [
        "WKElementActionTypeSaveImage",
        "WKElementActionTypeCopySubject",
        "WKElementActionTypeImageExtraction",
        "WKElementActionTypeRevealImage",
        "WKElementActionTypeViewSpatial",
        "WKElementActionPlayAnimation",
        "WKElementActionPauseAnimation"
    ]

    /// The image actions in [suggested], the element's own menu WebKit hands
    /// over when the app builds the menu instead.
    static func kept(from suggested: [UIMenuElement]) -> [UIMenuElement] {
        suggested.filter { element in
            guard let action = element as? UIAction else { return false }
            return identifiers.contains(action.identifier.rawValue)
        }
    }
}

/// One page's WebKit side: builds its web view, feeds its model through KVO and
/// answers the navigation and UI delegates. It lives as long as the web view
/// and has no tie to the view hierarchy, so a page keeps running while another
/// one is on screen.
final class MiniBrowserWebDriver: NSObject, WKNavigationDelegate, WKUIDelegate {
    /// Weak: the model owns this driver and its web view.
    private weak var model: MiniBrowserModel?
    /// The link a long press just peeked, so the press's release does not
    /// follow it as well.
    private var peekedLink: (url: URL, at: Date)?
    private var progressObservation: NSKeyValueObservation?
    /// A page load (and its server redirects) is under way. Redirects while
    /// a page loads are part of reaching it, never blocked.
    private var navigationInFlight = false
    /// The cleaned address this driver loads in place of a link. It is the
    /// link's own navigation, which the redirect rule already let through.
    private var cleanedLoad: URL?
    /// Whether the document that committed came in under the reader's
    /// certificate exception, as its own trust said at the commit.
    private var committedDocumentUnderCertificateException = false
    /// When the page on screen finished loading.
    private var pageFinishedAt: CFTimeInterval = 0
    private var loadingObservation: NSKeyValueObservation?
    private var urlObservation: NSKeyValueObservation?
    private var titleObservation: NSKeyValueObservation?
    private var backObservation: NSKeyValueObservation?
    private var forwardObservation: NSKeyValueObservation?
    private var themeColorObservation: NSKeyValueObservation?
    private var scrollObservation: NSKeyValueObservation?
    /// For re-basing the scroll origin after the chrome's clearance moves.
    private weak var webView: WKWebView?
    /// Last vertical offset, to read the scroll direction.
    private var lastScrollY: CGFloat = 0
    /// Downward travel since the last direction change. Hides the bar only
    /// after a committed scroll, not on the first jitter.
    private var scrollDownRun: CGFloat = 0
    /// The document the chrome last started over for, so one page resets once.
    private var currentDocumentURL: URL?
    /// The last address taken as a same-document route, so one change is
    /// handled once.
    private var lastRouteURL: URL?
    /// Counts the documents the page colour was asked of, so an answer about an
    /// older page cannot paint the one on screen.
    private var pageGeneration = 0
    /// The pull-to-refresh's own limit: a load that never reports back cannot
    /// leave the spinner going.
    private var refreshDeadline: Task<Void, Never>?
    /// A colour read already waiting while the page scrolls: a header that
    /// scrolls away changes the colour at the top, but one read per pause is
    /// enough.
    private var colorReadPending = false
    /// When the app's own banner handling last clicked a control on this page.
    /// A confirm() that follows within `CookieBannerConfirm.window` belongs to
    /// that choice, not to the reader.
    private var lastConsentClick: Date?

    init(model: MiniBrowserModel) {
        self.model = model
    }

    /// A new web view for [model], wired up and handed to it. A popup passes
    /// WebKit's own configuration, which ties the window to its opener.
    @MainActor
    @discardableResult
    static func attach(to model: MiniBrowserModel, configuration: WKWebViewConfiguration = WKWebViewConfiguration()) -> WKWebView {
        // A popup's configuration carries the opener's content controller. The
        // lists and scripts are swapped per site, so each page needs its own.
        configuration.userContentController = WKUserContentController()
        // Inline and PiP playback, plus the page always seeing itself in front,
        // so sound and video continue when the app is not.
        BackgroundPlayback.apply(to: configuration)
        configuration.applicationNameForUserAgent = BrowserNavigationPolicy.safariApplicationName(
            systemVersion: UIDevice.current.systemVersion
        )
        // A player's own fullscreen button then fills the screen, as it does
        // in Safari.
        configuration.preferences.isElementFullscreenEnabled = true
        // A script's window reaches `createWebViewWith`, where the popup
        // blocker decides and shows its notice. Off, WebKit drops it silently.
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = true
        // A popup already carries its opener's store, which must stay.
        if let id = model.privateDataID {
            let store = PrivateBrowsing.dataStore(id)
            if configuration.websiteDataStore !== store { configuration.websiteDataStore = store }
        }
        let driver = MiniBrowserWebDriver(model: model)
        // Cookie banner clicks by the app's own handling: the page reports
        // every control a script clicks, so a confirm() that follows can be
        // answered without a dialog.
        configuration.userContentController.add(
            CookieBannerClickHandler(driver: driver),
            contentWorld: .page,
            name: CookieBannerClicks.handlerName
        )
        configuration.userContentController.addScriptMessageHandler(
            BrowserGeolocation.Handler(model: model),
            contentWorld: .page,
            name: BrowserGeolocation.handlerName
        )
        BrowserGeolocation.addScript(to: configuration.userContentController)
        // Page translation reports back from its own world. The script itself
        // is injected on demand, when the reader asks for a translation.
        configuration.userContentController.add(
            PageTranslationHandler(translator: model.translation),
            contentWorld: PageTranslationScriptRunner.world,
            name: PageTranslationMessage.handlerName
        )
        // The blocked count's reports. The lists and scripts themselves go on
        // per page, in `decidePolicyFor`.
        configuration.userContentController.add(
            BlockedResourceReport.Handler(model: model),
            contentWorld: BlockedResourceReport.world,
            name: BlockedResourceReport.handlerName
        )
        // A page restored from WebKit's back/forward cache answers none of the
        // load callbacks, so it reports its own `pageshow` instead.
        configuration.userContentController.add(
            BrowserPageShow.Handler(driver: driver),
            name: BrowserPageShow.handlerName
        )
        BrowserPageShow.addScript(to: configuration.userContentController)

        let webView = MiniBrowserWebView(frame: .zero, configuration: configuration)
        webView.navigationDelegate = driver
        webView.uiDelegate = driver
        webView.allowsBackForwardNavigationGestures = true
        webView.isFindInteractionEnabled = true
        webView.isOpaque = false
        // Sites with a dark look show it in private pages, like the chrome, and
        // while "Force dark mode" darkens regardless of the device.
        webView.overrideUserInterfaceStyle = model.webInterfaceStyle
        webView.backgroundColor = .clear
        webView.scrollView.backgroundColor = .clear
        // Selection highlight, handles and the text caret sit on the page, not on
        // the app's chrome. The browser view is tinted with the app's ink (black
        // in light mode, white in dark), which vanished on pages of the same
        // colour, so the page keeps Safari's blue, readable on light and dark pages.
        webView.tintColor = .systemBlue

        // No auto-insets and no scroll-view content inset: the page fills the
        // web view exactly, and the chrome is reserved through
        // `obscuredContentInsets` instead (see MiniBrowserWebView).
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        webView.scrollView.contentInset = .zero
        webView.scrollView.automaticallyAdjustsScrollIndicatorInsets = false
        webView.scrollView.scrollIndicatorInsets = .zero

        // Pulling down at the top reloads, with the system's own control. Its
        // tint follows the page's own colour, since the spinner sits on the
        // page and not on the app's chrome (see `MiniBrowserModel.setThemeColor`).
        let refresh = UIRefreshControl()
        refresh.tintColor = MiniBrowserRefresh.spinnerTint(pageIsDark: nil)
        refresh.accessibilityLabel = String(localized: "browser.reload")
        refresh.addTarget(driver, action: #selector(MiniBrowserWebDriver.refreshPulled(_:)), for: .valueChanged)
        webView.refreshControl = refresh

        driver.setupObservers(for: webView)
        model.adopt(webView, driver: driver)
        return webView
    }

    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        guard navigationAction.targetFrame == nil else { return nil }
        let url = navigationAction.request.url
        if let url, !BrowserNavigationPolicy.loadsInWebView(url) {
            // A popup aimed at an app: never drop it silently. A tapped one
            // is handed over or asked about as in the main frame; a popup the
            // page made on its own asks instead of opening anything.
            MainActor.assumeIsolated {
                switch BrowserNavigationPolicy.externalSchemeAction(
                    url,
                    tapped: navigationAction.navigationType == .linkActivated,
                    mainFrame: true
                ) {
                case .openNow:
                    model?.openExternally(url)
                case .ask(let appName):
                    model?.confirmExternalOpen(url, appName: appName)
                case .block:
                    model?.confirmExternalOpen(
                        url,
                        appName: BrowserNavigationPolicy.appName(forScheme: url.scheme)
                    )
                }
            }
            return nil
        }
        if let url, PopupBlocking.blocksPopup(
            linkTapped: navigationAction.navigationType == .linkActivated,
            from: webView.url,
            to: url,
            sized: windowFeatures.width != nil || windowFeatures.height != nil
        ) {
            MainActor.assumeIsolated { model?.showBlockedNavigation(to: url, popup: true) }
            return nil
        }
        return MainActor.assumeIsolated {
            if let model, let host = model.host {
                // A real window: the page keeps its `window.opener`, and a
                // blank popup can still be given its address afterwards.
                return host.openPopup(from: model, url: url, configuration: configuration)
            }
            if let sameTab = BrowserNavigationPolicy.sameTabURL(url) {
                webView.load(URLRequest(url: sameTab))
            }
            return nil
        }
    }

    /// `window.close()`: the page that opened the window asks for it back.
    func webViewDidClose(_ webView: WKWebView) {
        MainActor.assumeIsolated {
            guard let model else { return }
            model.host?.pageRequestedClose(model)
        }
    }

    /// Long press on a link. A web link opens as a preview over the browser
    /// instead of offering a menu; anything else keeps the system's own
    /// behaviour. The empty configuration is what stops WebKit's own link
    /// menu from coming up with the peek.
    func webView(
        _ webView: WKWebView,
        contextMenuConfigurationForElement elementInfo: WKContextMenuElementInfo,
        completionHandler: @escaping (UIContextMenuConfiguration?) -> Void
    ) {
        // Previews off: no card over the page, but the link still answers with
        // its own actions, and a linked image keeps the image actions WebKit's
        // own menu would offer. Anything but a web link keeps WebKit's
        // behaviour.
        guard let model else {
            completionHandler(nil)
            return
        }
        if !model.linkPreviewsEnabled {
            guard let url = BrowserNavigationPolicy.sameTabURL(elementInfo.linkURL) else {
                completionHandler(nil)
                return
            }
            completionHandler(
                UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { suggested in
                    let open = UIAction(
                        title: String(localized: "browser.open_in_new_tab"),
                        image: UIImage(systemName: "plus.square.on.square")
                    ) { _ in
                        MainActor.assumeIsolated {
                            model.host?.openInNewPage(url, from: model)
                        }
                    }
                    let copy = UIAction(
                        title: String(localized: "browser.copy_link"),
                        image: UIImage(systemName: "link")
                    ) { _ in
                        MainActor.assumeIsolated {
                            model.copyLink(url)
                        }
                    }
                    let share = UIAction(
                        title: String(localized: "browser.share"),
                        image: UIImage(systemName: "square.and.arrow.up")
                    ) { _ in
                        MainActor.assumeIsolated {
                            model.presentShare(link: url)
                        }
                    }
                    return UIMenu(
                        children: [open, copy, share]
                            + BrowserImageMenuActions.kept(from: suggested)
                    )
                }
            )
            return
        }
        guard let url = BrowserNavigationPolicy.sameTabURL(elementInfo.linkURL),
              let host = model.host else {
            completionHandler(nil)
            return
        }
        // The empty configuration keeps the system's preview and menu away,
        // but WebKit then treats the lift as a tap: the link it peeked must
        // not be followed in the page under the card.
        peekedLink = (url, Date())
        completionHandler(
            UIContextMenuConfiguration(identifier: nil, previewProvider: nil, actionProvider: { _ in nil })
        )
        // No haptic of our own: the system's long press already gave one, and
        // a second right after it reads as a double tap.
        MainActor.assumeIsolated {
            let point = (webView as? MiniBrowserWebView)?.lastTouchPoint
            host.peekLink(url, from: model, at: point)
        }
    }

    // MARK: - What a page asks of the reader

    /// The peek the last long press raised is gone: nothing is left to cancel,
    /// so the next tap on that link follows it as any other.
    func peekEnded() {
        peekedLink = nil
    }

    /// The browser's question comes first. Granting here is what lets WebKit
    /// raise the system's camera or microphone dialog.
    func webView(
        _ webView: WKWebView,
        requestMediaCapturePermissionFor origin: WKSecurityOrigin,
        initiatedByFrame frame: WKFrameInfo,
        type: WKMediaCaptureType,
        decisionHandler: @escaping (WKPermissionDecision) -> Void
    ) {
        let kinds: [SitePermission] = switch type {
        case .camera: [.camera]
        case .microphone: [.microphone]
        case .cameraAndMicrophone: [.camera, .microphone]
        @unknown default: []
        }
        MainActor.assumeIsolated {
            guard let model, !kinds.isEmpty else {
                decisionHandler(.deny)
                return
            }
            model.requestPermission(kinds, host: origin.host) { granted in
                decisionHandler(granted ? .grant : .deny)
            }
        }
    }

    func webView(
        _ webView: WKWebView,
        runJavaScriptAlertPanelWithMessage message: String,
        initiatedByFrame frame: WKFrameInfo,
        completionHandler: @escaping () -> Void
    ) {
        MainActor.assumeIsolated {
            guard let model else {
                completionHandler()
                return
            }
            let answer = DialogAnswer<Void>(fallback: (), completionHandler)
            model.present(.alert(host: frame.securityOrigin.host, message: message, answer))
        }
    }

    func webView(
        _ webView: WKWebView,
        runJavaScriptConfirmPanelWithMessage message: String,
        initiatedByFrame frame: WKFrameInfo,
        completionHandler: @escaping (Bool) -> Void
    ) {
        MainActor.assumeIsolated {
            guard let model else {
                completionHandler(false)
                return
            }
            // The page is confirming the banner choice the app just made:
            // answer it here, so the reader never sees a dialog they did not
            // cause. Any other confirm stays their question.
            let mode = ContentBlocker.shared.settings.cookieBannerMode
            if CookieBannerConfirm.shouldAnswer(mode: mode, clickedAt: lastConsentClick, now: Date()) {
                lastConsentClick = nil
                completionHandler(true)
                return
            }
            let answer = DialogAnswer<Bool>(fallback: false, completionHandler)
            model.present(.confirm(host: frame.securityOrigin.host, message: message, answer))
        }
    }

    func webView(
        _ webView: WKWebView,
        runJavaScriptTextInputPanelWithPrompt prompt: String,
        defaultText: String?,
        initiatedByFrame frame: WKFrameInfo,
        completionHandler: @escaping (String?) -> Void
    ) {
        MainActor.assumeIsolated {
            guard let model else {
                completionHandler(nil)
                return
            }
            let answer = DialogAnswer<String?>(fallback: nil, completionHandler)
            model.present(.prompt(
                host: frame.securityOrigin.host,
                message: prompt,
                defaultText: defaultText ?? "",
                answer
            ))
        }
    }

    /// HTTP login, as on a router's page. A certificate the reader chose to go
    /// past is trusted by their own exception while the host presents that same
    /// certificate; every other certificate keeps WebKit's own handling.
    func webView(
        _ webView: WKWebView,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        let method = challenge.protectionSpace.authenticationMethod
        if method == NSURLAuthenticationMethodServerTrust,
           let trust = challenge.protectionSpace.serverTrust {
            let host = challenge.protectionSpace.host
            let fingerprint = leafCertificateFingerprint(trust)
            let trusted = MainActor.assumeIsolated {
                guard let model else { return false }
                return fingerprint.map {
                    model.sitePermissions.isCertificateTrusted(host: host, fingerprint: $0)
                } ?? false
            }
            guard trusted else {
                // The insecure page is about to show: keep the certificate it
                // presented, so accepting it stores that one and not another
                // the same host might serve later.
                if let fingerprint {
                    MainActor.assumeIsolated {
                        model?.rememberCertificateFingerprint(fingerprint, host: host)
                    }
                }
                completionHandler(.performDefaultHandling, nil)
                return
            }
            // The trust is the reader's exception, not the system's. The
            // document this loads says so for itself at its own commit, from
            // the certificate it actually has: WebKit reuses TLS sessions, so
            // a reload or a later page on this host often asks nothing at all.
            completionHandler(.useCredential, URLCredential(trust: trust))
            return
        }
        let asksForLogin = method == NSURLAuthenticationMethodHTTPBasic
            || method == NSURLAuthenticationMethodHTTPDigest
            || method == NSURLAuthenticationMethodNTLM
        MainActor.assumeIsolated {
            guard asksForLogin, let model else {
                completionHandler(.performDefaultHandling, nil)
                return
            }
            let answer = DialogAnswer<BrowserLogin?>(fallback: nil) { login in
                guard let login else {
                    // The server's own 401 page stays, as in Safari.
                    completionHandler(.rejectProtectionSpace, nil)
                    return
                }
                let credential = URLCredential(user: login.user, password: login.password, persistence: .forSession)
                completionHandler(.useCredential, credential)
            }
            model.present(.login(
                host: challenge.protectionSpace.host,
                failedBefore: challenge.previousFailureCount > 0,
                answer
            ))
        }
    }

    // MARK: - Downloads

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationResponse: WKNavigationResponse,
        decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void
    ) {
        let disposition = (navigationResponse.response as? HTTPURLResponse)?
            .value(forHTTPHeaderField: "Content-Disposition")
        let downloads = BrowserDownloadPolicy.shouldDownload(
            isMainFrame: navigationResponse.isForMainFrame,
            canShowMIMEType: navigationResponse.canShowMIMEType,
            contentDisposition: disposition
        )
        decisionHandler(downloads ? .download : .allow)
    }

    func webView(_ webView: WKWebView, navigationAction: WKNavigationAction, didBecome download: WKDownload) {
        startDownload(download, in: webView)
    }

    func webView(_ webView: WKWebView, navigationResponse: WKNavigationResponse, didBecome download: WKDownload) {
        startDownload(download, in: webView)
    }

    private func startDownload(_ download: WKDownload, in webView: WKWebView) {
        MainActor.assumeIsolated {
            // A link that opened a window only for its file leaves nothing to
            // show. The window closes once the file's question is answered, so
            // the reader still sees that question on the page that asked it.
            let closesPage = webView.url == nil && !webView.canGoBack
            BrowserDownloads.shared.adopt(
                download,
                from: model,
                closingPageWhenAnswered: closesPage
            )
        }
    }

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        preferences: WKWebpagePreferences,
        decisionHandler: @escaping (WKNavigationActionPolicy, WKWebpagePreferences) -> Void
    ) {
        preferences.preferredContentMode = (model?.requestsDesktopSite ?? false) ? .desktop : .mobile
        // `<a download>`, `blob:` files included.
        if navigationAction.shouldPerformDownload {
            decisionHandler(.download, preferences)
            return
        }
        // A long-pressed link already shows as a preview: the lift that ends
        // the press must not follow it in the page behind the card too. Only
        // that release, the peek's end, or age consumes the guard: an ad
        // frame loading between the press and its lift must not.
        if let peekedLink {
            let age = Date().timeIntervalSince(peekedLink.at)
            let target = navigationAction.request.url
            // While the card still shows the pressed link, the guard holds
            // however long the finger stays down; only its own release, the
            // peek's end or, after the card is gone, age consumes it.
            var stillPeeking = false
            if let peeking = MainActor.assumeIsolated({ model?.peekingLink }) {
                stillPeeking = PageTitle.sameDocument(peeking, peekedLink.url)
            }
            let isRelease = navigationAction.navigationType == .linkActivated
                && target.map { PageTitle.sameDocument(peekedLink.url, $0) } == true
            if isRelease, stillPeeking || age < 0.6 {
                self.peekedLink = nil
                // The press is over: a preview's own press guard goes with it.
                MainActor.assumeIsolated { model?.peekingLink = nil }
                decisionHandler(.cancel, preferences)
                return
            }
            if age >= 0.6, !stillPeeking {
                self.peekedLink = nil
                MainActor.assumeIsolated { model?.peekingLink = nil }
            }
        }
        let ownCleanedLoad = cleanedLoad.map { own in
            navigationAction.request.url.map { LinkCleaner.sameAddress(own.absoluteString, $0.absoluteString) } ?? false
        } ?? false
        if ownCleanedLoad { cleanedLoad = nil }
        let blocksRedirect = { (target: URL) in
            PopupBlocking.blocksRedirect(
                from: webView.url,
                to: target,
                navigationInFlight: self.navigationInFlight,
                pageFinishedAt: self.pageFinishedAt,
                lastTouchAt: MainActor.assumeIsolated { (webView as? MiniBrowserWebView)?.lastTouchAt ?? 0 },
                appLoadAt: MainActor.assumeIsolated { self.model?.appLoadAt ?? 0 },
                now: CACurrentMediaTime()
            )
        }
        if !ownCleanedLoad,
           navigationAction.targetFrame?.isMainFrame == true,
           navigationAction.navigationType == .other,
           let url = navigationAction.request.url,
           BrowserNavigationPolicy.loadsInWebView(url),
           blocksRedirect(url) {
            MainActor.assumeIsolated { model?.showBlockedNavigation(to: url, popup: false) }
            decisionHandler(.cancel, preferences)
            return
        }
        // Tracking parameters, redirect links and AMP viewers come off before
        // the page loads; the cleaned address comes back through here, so
        // HTTPS-only mode still sees it. Loaded here for the same reason as
        // the upgrade below.
        if navigationAction.targetFrame?.isMainFrame == true,
           navigationAction.navigationType == .linkActivated || navigationAction.navigationType == .other,
           navigationAction.request.httpMethod == nil || navigationAction.request.httpMethod == "GET",
           let url = navigationAction.request.url,
           BrowserNavigationPolicy.loadsInWebView(url),
           let cleaned = MainActor.assumeIsolated({ model?.cleanedLink(for: url) }) {
            decisionHandler(.cancel, preferences)
            // A redirect link the page followed on its own is judged by where
            // it leads, as if the page went there itself.
            if navigationAction.navigationType == .other, blocksRedirect(cleaned) {
                MainActor.assumeIsolated {
                    model?.cleanedLinkBlocked()
                    model?.showBlockedNavigation(to: cleaned, popup: false)
                }
                return
            }
            cleanedLoad = cleaned
            webView.load(URLRequest(url: cleaned))
            return
        }
        // HTTPS-only mode: the page loads anew over HTTPS. Loaded here, not
        // through the model, so the popup and redirect rules still see it as
        // the page's own navigation. A POST can't be replayed, and stays.
        if navigationAction.targetFrame?.isMainFrame == true,
           navigationAction.request.httpMethod == nil || navigationAction.request.httpMethod == "GET",
           let url = navigationAction.request.url,
           let secure = MainActor.assumeIsolated({ model?.httpsUpgrade(for: url) }) {
            decisionHandler(.cancel, preferences)
            // The cleaned link's own load keeps its standing over HTTPS.
            if ownCleanedLoad { cleanedLoad = secure }
            webView.load(URLRequest(url: secure))
            return
        }
        if navigationAction.targetFrame?.isMainFrame ?? true,
           let url = navigationAction.request.url,
           BrowserNavigationPolicy.loadsInWebView(url) {
            // Before the page starts loading, so its first requests already
            // see the site's lists and the cookie banner script.
            MainActor.assumeIsolated { model?.prepareBlocking(for: url) }
        }
        guard let url = navigationAction.request.url, !BrowserNavigationPolicy.loadsInWebView(url) else {
            decisionHandler(.allow, preferences)
            return
        }
        // Only a tap in the main frame may leave the app; a page that opens
        // another app on its own is ignored. A message app goes at once, any
        // other app is asked about first (see `externalSchemeAction`).
        switch BrowserNavigationPolicy.externalSchemeAction(
            url,
            tapped: navigationAction.navigationType == .linkActivated,
            mainFrame: navigationAction.targetFrame?.isMainFrame ?? true
        ) {
        case .openNow:
            model?.openExternally(url)
        case .ask(let appName):
            model?.confirmExternalOpen(url, appName: appName)
        case .block:
            break
        }
        decisionHandler(.cancel, preferences)
    }

    func setupObservers(for webView: WKWebView) {
        self.webView = webView
        if let miniWebView = webView as? MiniBrowserWebView {
            miniWebView.clearanceDidSettle = { [weak self] in
                self?.rebaseScrollOrigin()
            }
            miniWebView.refreshWasEnded = { [weak self] in
                self?.rebaseAfterRefreshEnds()
            }
        }

        progressObservation = webView.observe(\.estimatedProgress, options: [.new]) { [weak self] wv, _ in
            DispatchQueue.main.async {
                self?.model?.estimatedProgress = wv.estimatedProgress
            }
        }

        loadingObservation = webView.observe(\.isLoading, options: [.new]) { [weak self] wv, _ in
            DispatchQueue.main.async {
                self?.model?.isLoading = wv.isLoading
            }
        }

        urlObservation = webView.observe(\.url, options: [.new]) { [weak self] wv, _ in
            let url = wv.url
            // Read now: a page that gives itself a new address (pushState, a
            // SPA route) changes its URL with no load on the way, while every
            // new document's address arrives with one.
            let sameDocument = !wv.isLoading && self?.navigationInFlight != true
            DispatchQueue.main.async {
                // A step back or forward, or a fresh load, is a new document
                // for the chrome even when WebKit answers it from its cache.
                self?.startOver(for: url)
                self?.model?.updateCurrentURL(url)
                if sameDocument { self?.routeDidChange(url) }
            }
        }

        titleObservation = webView.observe(\.title, options: [.new]) { [weak self] wv, _ in
            DispatchQueue.main.async {
                self?.model?.adoptPageTitle(wv.title ?? "")
            }
        }

        backObservation = webView.observe(\.canGoBack, options: [.new]) { [weak self] wv, _ in
            DispatchQueue.main.async {
                self?.model?.canGoBack = wv.canGoBack
            }
        }

        forwardObservation = webView.observe(\.canGoForward, options: [.new]) { [weak self] wv, _ in
            DispatchQueue.main.async {
                self?.model?.canGoForward = wv.canGoForward
            }
        }

        if #available(iOS 15.0, *) {
            // The tag's own colour is not used, as in Safari: a change to it
            // only says the page may look different now.
            themeColorObservation = webView.observe(\.themeColor, options: [.new]) { [weak self] _, _ in
                DispatchQueue.main.async {
                    self?.readPageColor()
                }
            }
        }

        // KVO, not `scrollView.delegate`: WebKit owns that delegate and
        // replacing it breaks its own scrolling.
        scrollObservation = webView.scrollView.observe(\.contentOffset, options: [.new]) { [weak self, weak webView] scrollView, _ in
            // Reserving or releasing the chrome's space moves the offset
            // without a finger. Those moves must not drive the bar.
            guard (webView as? MiniBrowserWebView)?.scrollClearanceIsChanging != true else { return }
            let y = Self.pageScrollY(scrollView)
            let viewport = scrollView.bounds.height
            let content = scrollView.contentSize.height
            // Read here: the drag has ended by the time the hop below runs.
            let byReader = MiniBrowserBarScroll.isReaderScroll(
                isDragging: scrollView.isDragging,
                isDecelerating: scrollView.isDecelerating
            )
            DispatchQueue.main.async {
                self?.updateBarVisibility(
                    scrollY: y,
                    viewport: viewport,
                    contentHeight: content,
                    isUserDriven: byReader
                )
                self?.scheduleScrollColorRead()
            }
        }
    }

    /// Pushes the chrome's height into the page's layout viewport.
    func applyBottomClearance(_ clearance: CGFloat, to webView: WKWebView) {
        (webView as? MiniBrowserWebView)?.setBottomClearance(clearance)
    }

    /// The clearance change may have clamped the offset. Take whatever the
    /// page sits at now as the baseline, so the clamp is not read as the
    /// user scrolling up (which would bring the bar straight back).
    /// The minimized bar was tapped open. A page still rolling on from the
    /// swipe that folded the bar would fold it straight back, since its
    /// deceleration counts as the reader's scroll. The page stops where it
    /// is, as it does when a finger touches it, and its offset becomes the
    /// new baseline.
    func stopScrollForBar() {
        guard let scrollView = webView?.scrollView else { return }
        if scrollView.isDecelerating {
            scrollView.setContentOffset(scrollView.contentOffset, animated: false)
        }
        rebaseScrollOrigin()
    }

    private func rebaseScrollOrigin() {
        guard let scrollView = webView?.scrollView else { return }
        lastScrollY = Self.pageScrollY(scrollView)
        scrollDownRun = 0
    }

    // MARK: - Pull to refresh

    /// The reader pulled the page down at its top.
    @objc private func refreshPulled(_ sender: UIRefreshControl) {
        MainActor.assumeIsolated {
            guard let model else {
                sender.endRefreshing()
                return
            }
            // A pull starts at the top: the page is reloaded from there.
            model.reload(fromTop: true)
            startRefreshDeadline()
        }
    }

    /// The spinner ends with the load, and at the latest after ten seconds.
    private func startRefreshDeadline() {
        refreshDeadline?.cancel()
        refreshDeadline = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(10))
            guard !Task.isCancelled else { return }
            self?.finishRefresh()
        }
    }

    /// Ends the pull's spinner. The control's own collapse moves the scroll
    /// offset without a finger, so the bar's origin follows where it settles
    /// instead of reading the change as a scroll.
    private func finishRefresh() {
        refreshDeadline?.cancel()
        refreshDeadline = nil
        guard let control = (webView as? MiniBrowserWebView)?.refreshControl,
              control.isRefreshing else { return }
        control.endRefreshing()
        rebaseAfterRefreshEnds()
    }

    /// The control is still animating its inset away; its offset move is not
    /// the reader scrolling.
    private func rebaseAfterRefreshEnds() {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in
            self?.rebaseScrollOrigin()
        }
    }

    /// Tucks the bottom bar away once the page has scrolled down and
    /// brings it back as soon as the page scrolls up again. A short page,
    /// or the very top of a long one, always keeps the bar. The rule itself
    /// lives in `MiniBrowserBarScroll`; a move without a finger only becomes
    /// the new baseline.
    /// How far the page is scrolled from its top edge. A top inset (the
    /// status bar the page runs under on iOS 26) puts that edge below zero
    /// in the scroll view's own offset.
    private static func pageScrollY(_ scrollView: UIScrollView) -> CGFloat {
        scrollView.contentOffset.y + scrollView.adjustedContentInset.top
    }

    private func updateBarVisibility(scrollY: CGFloat, viewport: CGFloat, contentHeight: CGFloat, isUserDriven: Bool) {
        let delta = scrollY - lastScrollY
        let (decision, downRun) = MiniBrowserBarScroll.decision(
            delta: delta,
            scrollY: scrollY,
            viewportHeight: viewport,
            contentHeight: contentHeight,
            downRun: scrollDownRun,
            isUserDriven: isUserDriven
        )
        lastScrollY = scrollY
        scrollDownRun = downRun
        switch decision {
        case .keep: break
        case .show: model?.setScrollHidesBar(false)
        case .hide: model?.setScrollHidesBar(true)
        }
    }

    // MARK: - A page coming on screen

    /// The chrome starts over for the page [url] names: the bar is in place,
    /// the page's own offset is the scroll baseline, and its colour is read
    /// again. A back or a forward may put a page on screen with none of the
    /// load callbacks that used to carry this, so every signal lands here.
    private func startOver(for url: URL?) {
        // One document resets once, however many signals announce it.
        guard !PageTitle.sameDocument(url, currentDocumentURL) else { return }
        currentDocumentURL = url
        pageGeneration += 1
        lastScrollY = webView.map { Self.pageScrollY($0.scrollView) } ?? 0
        scrollDownRun = 0
        model?.setScrollHidesBar(false)
        // The answer replaces the previous page's colour, with the default
        // when this page has none. Not cleared first: a page that keeps its
        // address (a script changing the URL) would flash the default. Asked
        // again a moment later: on a step back the address changes before the
        // restored page is the one that answers scripts.
        readPageColor()
        let generation = pageGeneration
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in
            guard let self, generation == self.pageGeneration else { return }
            self.readPageColor()
        }
    }

    /// A page came back from the back/forward cache: its address is already
    /// known, so the reset is taken even though the URL did not change. A
    /// first show is left to the load callbacks.
    func pageShownAgain(persisted: Bool) {
        guard persisted, let webView else { return }
        currentDocumentURL = nil
        startOver(for: webView.url)
        // The restored document's own trust names the certificate its
        // connection used, exactly as the commit read it. The flag the page
        // that replaced it left behind is not this document's, so it is read
        // again on the way back in: a document held under the reader's
        // exception comes back still saying so, a secure one comes back secure.
        let restoredUnderCertificateException = documentCameInUnderCertificateException(webView)
        committedDocumentUnderCertificateException = restoredUnderCertificateException
        // The document came back translated, with the script state that
        // translated it: the tab starts it over and puts its own text back, and
        // the rules decide whether to translate it again.
        model?.pageDidRestoreFromCache(
            loadedUnderCertificateException: restoredUnderCertificateException
        )
    }

    /// The page gave itself a new address without loading a new document: a
    /// SPA route. Its content is new, so the translation rules are asked again.
    private func routeDidChange(_ url: URL?) {
        // A fragment-only move shows the same text; the rest is a new route.
        guard !PageTitle.sameDocument(url, lastRouteURL) else { return }
        lastRouteURL = url
        model?.pageRouteDidChange(url)
    }

    /// The colour at the top of the page may change as it scrolls, when a
    /// header scrolls away or a sticky one takes its place.
    private func scheduleScrollColorRead() {
        guard !colorReadPending else { return }
        colorReadPending = true
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.25) { [weak self] in
            guard let self else { return }
            self.colorReadPending = false
            self.readPageColor()
        }
    }

    /// The colour the page shows at its top edge, as Safari tints its bar.
    /// Every answer is checked against the document it was asked of: an older
    /// page answering late must not paint the page the reader is on now.
    private func readPageColor() {
        guard let webView else { return }
        let generation = pageGeneration
        let url = webView.url
        webView.evaluateJavaScript(Self.pageColorScript) { [weak self] result, _ in
            guard let self else { return }
            DispatchQueue.main.async {
                guard generation == self.pageGeneration,
                      PageTitle.sameDocument(url, self.webView?.url) else { return }
                self.model?.updateThemeColor(from: result as? String)
            }
        }
    }

    /// The colour at the page's top edge, the way Safari picks its tint:
    /// `theme-color` is ignored, since a site's brand colour often has nothing
    /// to do with what the page shows. Three points along the top edge are
    /// sampled, each walking up to the first element with a solid background;
    /// when two agree, that is the colour. Otherwise the body's or the
    /// document's own background, else the page's canvas colour, which
    /// follows its own `color-scheme`. Every CSS colour form is read through a
    /// one-pixel canvas. Nil while the page is still loading.
    ///
    /// Android port: `PAGE_COLOR_SCRIPT` in `ui/screens/MiniBrowserWebView.kt`.
    static let pageColorScript = """
    (function() {
        var pixel = document.createElement('canvas');
        pixel.width = 1;
        pixel.height = 1;
        var ctx = pixel.getContext('2d', { willReadFrequently: true });
        function solid(c) {
            if (!c || !ctx) return null;
            ctx.clearRect(0, 0, 1, 1);
            ctx.fillStyle = 'rgba(0, 0, 0, 0)';
            ctx.fillStyle = c;
            ctx.fillRect(0, 0, 1, 1);
            var d = ctx.getImageData(0, 0, 1, 1).data;
            if (d[3] < 230) return null;
            return 'rgb(' + d[0] + ', ' + d[1] + ', ' + d[2] + ')';
        }
        function backgroundOf(el) {
            for (; el && el.nodeType === 1; el = el.parentElement) {
                var c = solid(window.getComputedStyle(el).backgroundColor);
                if (c) return c;
            }
            return null;
        }
        if (!document.body) return null;
        var w = window.innerWidth;
        var xs = [w * 0.1, w * 0.5, w * 0.9];
        var seen = {};
        for (var i = 0; i < xs.length; i++) {
            var c = backgroundOf(document.elementFromPoint(xs[i], 1));
            if (c) {
                seen[c] = (seen[c] || 0) + 1;
                if (seen[c] >= 2) return c;
            }
        }
        var page = solid(window.getComputedStyle(document.body).backgroundColor)
            || solid(window.getComputedStyle(document.documentElement).backgroundColor);
        if (page) return page;
        if (document.readyState === 'loading') return null;
        var probe = document.createElement('zc-canvas-probe');
        probe.style.cssText = 'position:absolute!important;width:0!important;height:0!important;'
            + 'background:none!important;background-color:Canvas!important';
        document.documentElement.appendChild(probe);
        var canvas = solid(window.getComputedStyle(probe).backgroundColor);
        probe.remove();
        return canvas;
    })()
    """

    /// A control was clicked by a script on the page, which is how the app's
    /// banner handling answers a banner.
    func cookieBannerClicked() {
        lastConsentClick = Date()
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        navigationInFlight = true
        // A click from the page before this document is gone.
        lastConsentClick = nil
        DispatchQueue.main.async {
            self.model?.isLoading = true
        }
        // A new document starts at the top: drop the previous page's
        // scroll history so the bar's first decision is not carried over.
        lastScrollY = 0
        scrollDownRun = 0
        // A page that cannot scroll - an error page, a dead link - must not
        // leave the chrome tucked away with no way to bring it back.
        DispatchQueue.main.async {
            self.model?.setScrollHidesBar(false)
        }
    }

    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
        // A committed document is on screen: the chrome starts over for it,
        // even when it is the previous page coming back. Every commit counts
        // as a new document for the colour, so a reload of the same address
        // cannot take the previous document's late answer.
        pageGeneration += 1
        // The address arrives with the document; whatever the page asked of
        // itself before this belongs to the document that is gone.
        lastRouteURL = webView.url
        startOver(for: webView.url)
        // This document's own trust names the certificate its connection used:
        // not secure when that is the one the reader accepted. Read here, so a
        // reload served from the cached TLS session - with no challenge to
        // watch - says the same as the first load did.
        let loadedUnderCertificateException = documentCameInUnderCertificateException(webView)
        committedDocumentUnderCertificateException = loadedUnderCertificateException
        DispatchQueue.main.async {
            self.model?.pageDidCommit(loadedUnderCertificateException: loadedUnderCertificateException)
            // A new document starts at 100%: this lands before the page is
            // painted, so the zoom never jumps in front of the reader.
            self.model?.applyPageZoom(force: true)
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        navigationInFlight = false
        pageFinishedAt = CACurrentMediaTime()
        // The commit may have read the page's trust before WebKit settled it:
        // the finished document has it now, so its state is read once more.
        let settled = documentCameInUnderCertificateException(webView)
        if settled != committedDocumentUnderCertificateException {
            committedDocumentUnderCertificateException = settled
            DispatchQueue.main.async {
                self.model?.documentCertificateDidResolve(loadedUnderCertificateException: settled)
            }
        }
        // The reloaded document is laid out, but WebKit may still settle the
        // offset against the chrome's clearance; put the reader back after it.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.12) { [weak self] in
            self?.model?.restoreScrollAfterReload()
            // A link opened from its preview: settle the reader at the spot
            // they had read to, now that late content has laid out too.
            Task { @MainActor [weak self] in
                await self?.model?.applyPendingScrollAnchor(final: true)
            }
        }
        // The document the reader sees is settled: read its colour once more,
        // since a page can set its theme after its first paint.
        startOver(for: webView.url)
        readPageColor()
        DispatchQueue.main.async {
            self.model?.isLoading = false
            self.finishRefresh()
            self.model?.updateCurrentURL(webView.url)
            if let model = self.model { model.host?.pageDidFinishLoading(model) }
            self.model?.adoptPageTitle(webView.title ?? "")
            self.model?.recordVisit()
            // The document is settled: the reader's own rules may translate it.
            self.model?.translatePageIfNeeded()
            // A page whose own scripts rewrote the root style gets the
            // zoom back once it has settled.
            self.model?.applyPageZoom(force: true)
        }
    }

    /// The document in the web view came in under the reader's certificate
    /// exception: the leaf certificate its connection actually used is the one
    /// the reader accepted for that host. Read from the page's own server trust
    /// rather than from the challenge, which a reused TLS session skips.
    private func documentCameInUnderCertificateException(_ webView: WKWebView) -> Bool {
        guard let host = webView.url?.host,
              let trust = webView.serverTrust,
              let fingerprint = leafCertificateFingerprint(trust) else { return false }
        return MainActor.assumeIsolated {
            model?.isPageCertificateTrusted(host: host, fingerprint: fingerprint) ?? false
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        navigationInFlight = false
        DispatchQueue.main.async {
            self.model?.isLoading = false
            self.finishRefresh()
            // The page may now be an error page that cannot scroll.
            self.model?.setScrollHidesBar(false)
        }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        navigationInFlight = false
        DispatchQueue.main.async {
            self.model?.isLoading = false
            self.finishRefresh()
            self.model?.setScrollHidesBar(false)
            self.model?.loadDidFail(error)
        }
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        DispatchQueue.main.async {
            self.model?.isLoading = false
            self.finishRefresh()
            guard let model = self.model else { return }
            // A page out of sight just reloads when it comes back.
            if model.host?.pageProcessDidTerminate(model) != true {
                model.webContentProcessDidTerminate()
            }
        }
    }
}

/// The page script behind WebKit's back/forward cache, and its handler.
///
/// A page taken from the cache is put back with its scroll position and its
/// old theme colour, and WebKit runs none of the callbacks a load would. The
/// page says so itself instead, so the chrome can start over for it.
enum BrowserPageShow {
    static let handlerName = "zenPageShow"

    static func addScript(to controller: WKUserContentController) {
        controller.addUserScript(WKUserScript(
            source: script,
            injectionTime: .atDocumentStart,
            forMainFrameOnly: true
        ))
    }

    static let script = """
    (function () {
      if (window.__zenPageShow) return;
      window.__zenPageShow = true;
      window.addEventListener('pageshow', function (event) {
        try {
          window.webkit.messageHandlers.\(handlerName).postMessage({ persisted: event.persisted });
        } catch (e) {}
      });
    })();
    """

    /// Weak to the driver, which owns the web view holding this handler.
    final class Handler: NSObject, WKScriptMessageHandler {
        private weak var driver: MiniBrowserWebDriver?

        init(driver: MiniBrowserWebDriver) {
            self.driver = driver
        }

        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            guard message.frameInfo.isMainFrame else { return }
            let persisted = (message.body as? [String: Any])?["persisted"] as? Bool ?? false
            MainActor.assumeIsolated {
                driver?.pageShownAgain(persisted: persisted)
            }
        }
    }
}

/// The page reports a control that something other than a tap clicked.
final class CookieBannerClickHandler: NSObject, WKScriptMessageHandler {
    private weak var driver: MiniBrowserWebDriver?

    init(driver: MiniBrowserWebDriver) {
        self.driver = driver
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        MainActor.assumeIsolated {
            driver?.cookieBannerClicked()
        }
    }
}

/// The SHA-256 of the leaf certificate a server trust presents, as lowercase
/// hex: the name the reader's certificate exception is pinned to.
private func leafCertificateFingerprint(_ trust: SecTrust) -> String? {
    guard let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate],
          let leaf = chain.first else { return nil }
    return SHA256.hash(data: SecCertificateCopyData(leaf) as Data)
        .map { String(format: "%02x", $0) }
        .joined()
}
