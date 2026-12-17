package de.kjell.zencompanion.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JavascriptInterface
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.viewinterop.AndroidView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import de.kjell.zencompanion.StoreScreenshots
import de.kjell.zencompanion.BuildConfig
import de.kjell.zencompanion.data.BlockCategory
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.LinkCleaner
import de.kjell.zencompanion.data.LinkCleaning
import de.kjell.zencompanion.data.ForceDarkSchedule
import de.kjell.zencompanion.data.SitePermission
import de.kjell.zencompanion.data.SitePermissionStore
import de.kjell.zencompanion.data.certificateFingerprint
import de.kjell.zencompanion.data.documentLoadedUnderCertificateException
import de.kjell.zencompanion.ui.browser.AppLoadClock
import de.kjell.zencompanion.ui.browser.AppOffer
import de.kjell.zencompanion.ui.browser.BackgroundPlayback
import de.kjell.zencompanion.ui.browser.BrowserDownload
import de.kjell.zencompanion.ui.browser.BrowserPrompt
import de.kjell.zencompanion.ui.browser.ForceDarkScript
import de.kjell.zencompanion.ui.browser.blockedResponse
import de.kjell.zencompanion.ui.browser.COSMETIC_SCRIPT
import de.kjell.zencompanion.ui.browser.CosmeticBridge
import de.kjell.zencompanion.ui.browser.MEDIA_BACKGROUND_SCRIPT
import de.kjell.zencompanion.ui.browser.MEDIA_BRIDGE_NAME
import de.kjell.zencompanion.ui.browser.MediaBridge
import de.kjell.zencompanion.ui.browser.MiniBrowserZoom
import de.kjell.zencompanion.ui.browser.PlaybackWebView
import de.kjell.zencompanion.ui.browser.POPUP_WINDOW_SCRIPT
import de.kjell.zencompanion.ui.browser.PageBlocker
import de.kjell.zencompanion.ui.browser.PopupBlocking
import de.kjell.zencompanion.ui.browser.PopupWindowBridge
import de.kjell.zencompanion.ui.browser.PopupWindowDecision
import de.kjell.zencompanion.ui.browser.PrivateBrowsing
import de.kjell.zencompanion.ui.browser.downloadReferrer
import de.kjell.zencompanion.ui.browser.grantableResources
import de.kjell.zencompanion.ui.browser.sitePermissionsFor
import de.kjell.zencompanion.ui.components.externalAppLabel
import de.kjell.zencompanion.ui.components.nonBrowserApp
import de.kjell.zencompanion.ui.components.nonBrowserAppLabel
import de.kjell.zencompanion.ui.components.openURLInApp
import de.kjell.zencompanion.ui.components.openURLExternally
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.util.PageTitle
import java.io.ByteArrayInputStream
import java.util.Locale

/** Chrome-like desktop user agent for the "Request Desktop Site" toggle. */
private const val DesktopUserAgent =
    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MiniBrowserWebView(
    initialUrl: String?,
    /** A private page's WebView runs on its own profile. */
    privateProfile: String? = null,
    /** What the private tab lock knows this page by: see `PageSession.privateLockId`. */
    privateLockId: String? = null,
    /**
     * The page's site answers, its certificate exceptions among them: a host
     * the reader chose to go past loads instead of stopping at the error.
     */
    certificateExceptions: SitePermissionStore,
    isAddressFocused: Boolean,
    desktopSite: Boolean,
    /** 1.0 = 100%. Page zoom for the page's document. */
    pageZoom: Float,
    /** The page's own colour: the pull indicator has to sit on it and contrast. */
    pageThemeColor: Color?,
    /** The back and forward list to come back to, if the page has one. */
    savedHistory: () -> Bundle?,
    /** The `window.open` this WebView answers, if it is a popup's page. */
    takePopup: () -> Message?,
    /**
     * A link chosen while the page slept, if one is waiting. It loads after the
     * page's own back/forward list is restored, so it lands on top of that list
     * and Back returns to the page the reader left.
     */
    takeWakeLoad: () -> String? = { null },
    onWebViewCreated: (WebView) -> Unit,
    /** The WebView is about to be destroyed. */
    onWebViewReleased: (WebView) -> Unit,
    /** A tapped new-window link: its window becomes a new page. */
    onOpenPopup: (message: Message, appOffer: AppOffer?) -> Unit,
    /** `window.close()`. */
    onCloseWindow: () -> Unit,
    /** A popup the page tried without a tap, at another site's address. */
    onBlockedPopup: (String) -> Unit,
    /** A cross-site redirect the page tried with no recent tap. */
    onBlockedRedirect: (String) -> Unit,
    /**
     * A tapped link that leaves for another app: the screen asks the reader
     * first. [appLabel] names the app that answers it, or is null when none does.
     */
    onExternalAppRequested: (appLabel: String?, open: () -> Unit) -> Unit,
    /** Long press on a link or an image. */
    /**
     * A long press found something. The second value is where the finger
     * came down, in window pixels, so a link's preview can grow out of it.
     */
    onHitLongPress: (BrowserHitMenu, androidx.compose.ui.geometry.Offset?) -> Unit,
    onLoadingChange: (Boolean) -> Unit,
    /** The document finished loading. */
    onPageLoaded: () -> Unit,
    /** The main frame finished loading, once per document (automatic translation). */
    onDocumentLoaded: (String) -> Unit = {},
    /** The address changed inside the same document, as a single-page app does. */
    onRouteChange: (String) -> Unit = {},
    /** The WebView drew the new page for the first time. */
    onPageDrawn: () -> Unit = {},
    /** The reader pulled the page down: reload it as the bar's button does. */
    onPullRefresh: () -> Unit,
    /** False while something over the page owns the gestures. */
    pullToRefreshEnabled: Boolean,
    onSiteThemeColorChange: (Color?) -> Unit,
    onCurrentUrlChange: (String) -> Unit,
    onCanGoBackChange: (Boolean) -> Unit,
    onCanGoForwardChange: (Boolean) -> Unit,
    onTextInputChange: (TextFieldValue) -> Unit,
    onTitleChange: (String) -> Unit,
    onProgressChange: (Float) -> Unit,
    /** A fresh document started: the chrome comes back and the error panel goes. */
    onPageStarted: () -> Unit,
    /**
     * The main frame has a document of its own now, at first paint or at the
     * end of a load that did not fail. A load that fails before this put
     * nothing in the view: the page before it is still what is on screen.
     */
    onDocumentCommitted: (loadedUnderCertificateException: Boolean) -> Unit = {},
    onLoadFailed: (BrowserPageError, String) -> Unit,
    onRendererGone: (String?) -> Unit,
    /** A link nobody can take: no app handles it, or the page never loaded. */
    onLinkUnavailable: () -> Unit,
    /** What the page asks of the reader or the system. */
    requests: PageRequests,
    /** The page's scroll offset, and whether the reader's own scrolling moved it. */
    onScrollChange: (scrollY: Int, userDriven: Boolean) -> Unit,
    onFindResult: (active: Int, total: Int) -> Unit,
    /** Decides which requests get an empty answer, and counts them. */
    blocker: PageBlocker,
    /** One message from the page translation script, as it posted it. */
    onTranslationMessage: (String) -> Unit = {},
    /** The autoconsent bundle; the script around it follows the switches. */
    consentBundle: String?,
    /** Passed so a change recomposes; the current value is read from [ContentBlocking]. */
    blockingSettings: ContentBlockingSettings,
    /**
     * Bumped to reload after a blocking change. The reload waits until the
     * new switches and script are in place, so it can't load with the old ones.
     */
    blockingReload: Int,
    /** Dark Reader on every page, when [forceDarkSchedule] says. */
    forceDark: Boolean,
    /** Always, or only while the device itself is dark. */
    forceDarkSchedule: ForceDarkSchedule,
    /**
     * Answer a page's JavaScript dialogs with the fallback answer and show
     * none. A preview card does this: a native dialog would cover the card,
     * and the page it belongs to with it.
     */
    answerJavaScriptDialogsInline: Boolean = false,
) {
    // The factory runs once; read the live callbacks instead of the first values.
    val addressFocused by rememberUpdatedState(isAddressFocused)
    val textInputChange by rememberUpdatedState(onTextInputChange)
    val onPageStart by rememberUpdatedState(onPageStarted)
    val documentCommitted by rememberUpdatedState(onDocumentCommitted)
    val loadFailed by rememberUpdatedState(onLoadFailed)
    val rendererGone by rememberUpdatedState(onRendererGone)
    val linkUnavailable by rememberUpdatedState(onLinkUnavailable)
    val openPopup by rememberUpdatedState(onOpenPopup)
    val closeWindow by rememberUpdatedState(onCloseWindow)
    val blockedPopup by rememberUpdatedState(onBlockedPopup)
    val blockedRedirect by rememberUpdatedState(onBlockedRedirect)
    val externalAppRequested by rememberUpdatedState(onExternalAppRequested)
    val hitLongPress by rememberUpdatedState(onHitLongPress)
    val pullRefresh by rememberUpdatedState(onPullRefresh)
    val webViewReleased by rememberUpdatedState(onWebViewReleased)
    val translationMessage by rememberUpdatedState(onTranslationMessage)
    val documentLoaded by rememberUpdatedState(onDocumentLoaded)
    val routeChange by rememberUpdatedState(onRouteChange)
    val consent = remember { ConsentScriptSlot(handledReload = blockingReload) }
    val linkCleaner = remember { LinkCleaner { SystemClock.uptimeMillis() } }
    // Link cleaning follows tracker blocking: off in Settings, for the page
    // the reader is on, for a host the link leads to, or while the page shows
    // without blocking, the link loads as it is.
    fun cleaningAllowed(pageUrl: String?): (String?) -> Boolean {
        val settings = ContentBlocking.settings.value
        val pageHost = pageUrl?.let(LinkCleaning::host)
        val on = !blocker.showingOriginal && settings.isOn(BlockCategory.TRACKERS, pageHost)
        return { host -> on && settings.isOn(BlockCategory.TRACKERS, host) }
    }
    val pageZoomSlot = remember { PageZoomSlot() }
    val desktopViewport = remember { DesktopViewportSlot() }
    // Element hiding runs in every frame when the WebView can; otherwise once
    // the main document starts, which is all an older WebView offers.
    val cosmeticAtDocumentStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
    val forceDarkSlot = remember { ForceDarkSlot() }
    // The app's own night mode, never a private page's forced dark look.
    val deviceIsDark = isSystemInDarkTheme()
    val forceDarkActive = forceDark &&
        (forceDarkSchedule == ForceDarkSchedule.ALWAYS || deviceIsDark || privateProfile != null)
    // The indicator sits on the page, so it takes the app's own ink and paper.
    val zen = LocalZenColors.current

    // Native Android WebView, inside the platform's pull-to-refresh indicator.
    AndroidView(
        factory = { ctx ->
            // The page a tapped link is loading. A certificate error reports only
            // its own address, and the WebView may still show the previous page.
            var mainFrameRequest: String? = null
            // HTTPS-only mode: the https:// address loaded in place of an
            // http:// one. A load that fails on it says the site has no HTTPS
            // rather than that it is down.
            var upgradedLoad: String? = null
            fun httpsUpgrade(url: String): String? {
                if (!BrowserSettings.httpsOnly(ctx)) {
                    upgradedLoad = null
                    return null
                }
                return HttpsOnly.upgrade(url)?.also { upgradedLoad = it }
            }
            // What the popup and redirect rules need from this document: a
            // load under way, when the last one finished, and the reader's
            // last touch. `null`/zero until they happen.
            var navigationInFlight = false
            var pageFinishedAt = 0L
            var lastTouchAt = 0L
            // Where that touch came down, in window pixels.
            var lastTouchInWindow: androidx.compose.ui.geometry.Offset? = null
            // When the reader last tapped a link in the main frame. A search
            // result often reaches its site through a hop of its own (a
            // redirect page) that no longer carries the tap; those hops still
            // belong to it for handing the site to its app.
            var linkTapAt = 0L
            val popupWindows = PopupWindowBridge()
            // The window this WebView was made to show, if any. Read before the
            // WebView exists: its window starts loading the moment it is handed over.
            val popup = takePopup()
            val history = savedHistory()
            // Read before the WebView loads: what it was showing comes first.
            val wakeLoad = takeWakeLoad()
            // A popup's window is the opener's WebContents, which arrives after
            // the WebView and its scripts do: see `installPageScripts` and the
            // hand injection in the WebView client.
            val popupWindow = popup != null
            // Whether this document has finished: a same-document address change
            // only comes after that, so a load's own history update is no route.
            var documentFinished = false
            // A main-frame load is under way and its document is not in the
            // view yet. Until it is, the previous document is what the reader
            // sees: a load that fails is revealed as it was, translation and
            // all, so it only ends when a new document really takes its place.
            var awaitingDocumentCommit = false
            // Whether the main-frame load under way reported a failure. One that
            // did put no document in, so its finish is no commit either.
            var mainFrameFailed = false
            // The certificate-exception status last reported for the document
            // in the page. A back or forward step can restore a document with
            // no commit callback at all; the history update reports it instead
            // (see `doUpdateVisitedHistory`).
            var reportedDocumentCertificateException = false
            // The destination document is in the page. Called twice for one load
            // and after a failure, it does nothing.
            val documentTookPage = { committedView: WebView?, committedUrl: String? ->
                if (awaitingDocumentCommit) {
                    awaitingDocumentCommit = false
                    // The page's own certificate decides, not an SSL error that
                    // a reload (Chromium remembers the proceed) never raises.
                    val certificateException = documentUsesCertificateException(
                        committedView,
                        committedUrl,
                        certificateExceptions,
                    )
                    reportedDocumentCertificateException = certificateException
                    documentCommitted(certificateException)
                }
            }
            val page = BrowserPullRefresh(ctx)
            // The WebView answers `prefers-color-scheme` from its theme, so it
            // gets one on purpose: the app's own theme is a dark platform theme
            // in both modes and would make every site dark on a light phone.
            // Dark for the system's dark mode and for private pages (like the
            // chrome), and while force dark mode always applies, so a site
            // with its own dark mode shows it on a light phone. Only the
            // site's own dark look, no algorithmic darkening, as on iOS.
            val isPrivate = privateProfile != null
            val wantsDarkTheme = deviceIsDark || isPrivate ||
                (forceDark && forceDarkSchedule == ForceDarkSchedule.ALWAYS)
            page.onPageTouch = { lastTouchAt = SystemClock.uptimeMillis() }
            // Keeps its window "visible" to Chromium while it plays (see PlaybackWebView).
            val webView = PlaybackWebView(
                ContextThemeWrapper(
                    ctx,
                    if (wantsDarkTheme) {
                        android.R.style.Theme_DeviceDefault_NoActionBar
                    } else {
                        android.R.style.Theme_DeviceDefault_Light_NoActionBar
                    },
                ),
            )
            // A typed address, a link from another app or a bookmark: cleaned,
            // then upgraded to HTTPS.
            webView.addressRewrite = { url ->
                val cleaned = linkCleaner.cleaned(url, cleaningAllowed(webView.url))
                cleaned?.let { httpsUpgrade(it) ?: it } ?: httpsUpgrade(url)
            }
            // The document-start script needs the WebView feature once; older
            // WebViews get it when the page commits (see `onPageCommitVisible`).
            val mediaAtDocumentStart =
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
            // Before the WebView does anything: the profile cannot change later.
            // A private page without its profile loads nothing at all.
            val canLoad = privateProfile == null || PrivateBrowsing.adopt(webView, privateProfile)
            // Chromium's table of accepted certificates is the app's, not this
            // page's, and outlives a forgotten answer. It starts empty for every
            // page, so the store alone answers each certificate question; a
            // private page's own answer is dropped again once its load is on
            // its way (see `onReceivedSslError`).
            webView.clearSslPreferences()
            // The page's own jar: a private page's sign-in lives in its profile.
            val jar = if (isPrivate && canLoad) PrivateBrowsing.cookies(webView) else CookieManager.getInstance()
            page.addView(
                webView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
            page.webView = webView
            // What a document of this WebView needs before its first line runs:
            // the bridges the page scripts call, and the two scripts that must
            // start with the document. A window opened by `window.open` gets
            // the opener's own WebContents in `sendToTarget`, and a script
            // registered here stays with the WebContents it was registered on:
            // so this runs again for a popup window, once its contents are in.
            var colorReadPending = false
            // The colour at the page's top changes as a header scrolls away;
            // one read per pause in the scrolling is enough.
            val readColorAfterScroll = Runnable {
                colorReadPending = false
                webView.evaluateJavascript(PAGE_COLOR_SCRIPT) { result ->
                    onSiteThemeColorChange(parseCssColor(result))
                }
            }
            // A WebView scrolls its content internally, so its own
            // `setOnScrollChangeListener` never fires. The page reports its
            // scroll offset instead; only that int crosses the bridge. It also
            // says whether this touch may pull the page down.
            val scrollBridge = ScrollBridge(
                onScroll = { scrollY, userDriven ->
                    webView.post {
                        onScrollChange(scrollY, userDriven)
                        if (!colorReadPending) {
                            colorReadPending = true
                            webView.postDelayed(readColorAfterScroll, 250)
                        }
                    }
                },
                onPull = { allowed -> webView.post { page.pageAllowsPull = allowed } },
            )
            fun installPageScripts(view: WebView) {
                requests.installPageFileBridge(view)
                // A popup's address and features, reported just before it opens.
                view.addJavascriptInterface(popupWindows, POPUP_BRIDGE_NAME)
                // The element rules are asked per document, so a site's own
                // rules and the switches are current without swapping a script.
                view.addJavascriptInterface(CosmeticBridge(blocker), COSMETIC_BRIDGE_NAME)
                view.addJavascriptInterface(scrollBridge, SCROLL_BRIDGE_NAME)
                if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                    WebViewCompat.addDocumentStartJavaScript(view, POPUP_WINDOW_SCRIPT, setOf("*"))
                    WebViewCompat.addDocumentStartJavaScript(view, COSMETIC_SCRIPT, setOf("*"))
                }
            }
            // A link to another app, chosen by a tap. Mail, dialer and messages
            // go at once; every other scheme is named and confirmed first.
            fun openAppNow(uri: Uri) {
                if (!openURLExternally(ctx, uri)) linkUnavailable()
            }
            fun askForApp(uri: Uri) {
                externalAppRequested(externalAppLabel(ctx, uri)) { openAppNow(uri) }
            }
            // A tapped web link to another site whose app is installed (an
            // app link, such as YouTube's): the app takes it at once, or, when
            // the reader asks to be asked, the page loads here and the app is
            // offered in a notice. True when the app took it.
            fun appLinkAction(fromUrl: String?, uri: Uri, hasGesture: Boolean, isMainFrame: Boolean): BrowserLinkAction =
                webLinkAction(
                    fromUrl = fromUrl,
                    toUrl = uri.toString(),
                    hasGesture = hasGesture,
                    isMainFrame = isMainFrame,
                    askBeforeApps = BrowserSettings.askBeforeOpeningApps(ctx),
                    hasApp = { nonBrowserApp(ctx, uri) != null },
                )
            fun handOffToApp(fromUrl: String?, uri: Uri, hasGesture: Boolean, isMainFrame: Boolean): Boolean =
                when (appLinkAction(fromUrl, uri, hasGesture, isMainFrame)) {
                    BrowserLinkAction.OPEN_NOW -> openURLInApp(ctx, uri)
                    BrowserLinkAction.ASK -> {
                        externalAppRequested(nonBrowserAppLabel(ctx, uri)) {
                            if (!openURLInApp(ctx, uri)) linkUnavailable()
                        }
                        false
                    }
                    else -> false
                }
            page.setOnRefreshListener {
                // A page that never reports back must not keep the spinner going.
                page.beginRefreshTimeout()
                pullRefresh()
            }
            webView.apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                // Logins set up on one site often read their cookie from another.
                jar.setAcceptThirdPartyCookies(this, true)
                // Password managers fill the page through the system's autofill.
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
                installPageScripts(this)
                // A page keeps believing it is on screen, so its own player does
                // not pause when the reader leaves the app, and it says whether
                // it still has sound (see BackgroundPlayback).
                addJavascriptInterface(MediaBridge(ctx.applicationContext, this, isPrivate, privateLockId), MEDIA_BRIDGE_NAME)
                if (mediaAtDocumentStart) {
                    WebViewCompat.addDocumentStartJavaScript(this, MEDIA_BACKGROUND_SCRIPT, setOf("*"))
                }
                // The page is answering this touch for a few seconds after it.
                setOnTouchListener { view, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        lastTouchAt = SystemClock.uptimeMillis()
                        val origin = IntArray(2)
                        view.getLocationInWindow(origin)
                        lastTouchInWindow = androidx.compose.ui.geometry.Offset(
                            origin[0] + event.x,
                            origin[1] + event.y,
                        )
                    }
                    false
                }
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    setSupportZoom(true)
                    builtInZoomControls = true
                    displayZoomControls = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    // target=_blank and window.open do nothing unless this is on.
                    setSupportMultipleWindows(true)
                    javaScriptCanOpenWindowsAutomatically = true
                }
                // A private page without its profile stays shut for good,
                // whatever is typed into it later: nothing reaches the network,
                // and nothing runs that could write into the phone's own data.
                if (!canLoad) {
                    settings.blockNetworkLoads = true
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.javaScriptEnabled = false
                    settings.domStorageEnabled = false
                    settings.databaseEnabled = false
                }
                // Passkeys for any site, the way a browser asks for them. Opt-in in
                // Settings: a password manager has to trust Tara Browser first
                // (Google Password Manager has not yet), or every attempt fails.
                if (BrowserSettings.getBrowserPasskeys(ctx) &&
                    WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)
                ) {
                    WebSettingsCompat.setWebAuthenticationSupport(
                        settings,
                        WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_BROWSER,
                    )
                }
                // The stock user agent, restored when desktop mode is turned off.
                tag = settings.userAgentString
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        // Its server redirects are part of reaching this page.
                        navigationInFlight = true
                        // A new document has not finished, and cannot be a route.
                        documentFinished = false
                        // It is not in the page yet either: until it commits, the
                        // view still shows the document before it.
                        awaitingDocumentCommit = true
                        mainFrameFailed = false
                        // A new document cannot still be reading the old one's file.
                        requests.closePageFiles()
                        // Back and forward can skip the main-frame request.
                        url?.let { blocker.pageStarted(it, isReload = false) }
                        // Leaving the page shown as the original: this document
                        // started with the script that skipped it, so run the
                        // current one now as well.
                        view?.let { consent.sync(it, blocker, consentBundle, runNow = true) }
                        // Older WebViews have no document-start script: run the
                        // popup and element scripts on the document that just
                        // started.
                        if (!cosmeticAtDocumentStart) {
                            view?.evaluateJavascript(POPUP_WINDOW_SCRIPT, null)
                            view?.evaluateJavascript(COSMETIC_SCRIPT, null)
                        }
                        // A popup window's first document began before its
                        // WebContents reached this WebView, so the scripts it
                        // registered then never saw it: run them here and at
                        // first paint too, for every document it opens. Each
                        // one runs once per document, so this is harmless.
                        if (popupWindow && view != null) {
                            view.evaluateJavascript(POPUP_WINDOW_SCRIPT, null)
                            view.evaluateJavascript(COSMETIC_SCRIPT, null)
                        }
                        // A failed load reports its error after this, so the
                        // new page always starts without the old panel.
                        onPageStart()
                        onLoadingChange(true)
                        url?.let { onCurrentUrlChange(it) }
                        onCanGoBackChange(view?.canGoBack() == true)
                        onCanGoForwardChange(view?.canGoForward() == true)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        // A Hard Reload skipped the cache for one load only; a
                        // page shut off from the network keeps its own setting.
                        view?.settings?.let { webSettings ->
                            if (!webSettings.blockNetworkLoads &&
                                webSettings.cacheMode == WebSettings.LOAD_NO_CACHE
                            ) {
                                webSettings.cacheMode = WebSettings.LOAD_DEFAULT
                            }
                        }
                        // A page just loaded may still finish its own redirect.
                        // A fragment change finishes without a start: it is no
                        // new document, so the settling time is not restarted.
                        if (navigationInFlight) pageFinishedAt = SystemClock.uptimeMillis()
                        navigationInFlight = false
                        // However the load ended, the pull's indicator is done.
                        page.finishRefresh()
                        // Whatever the document-start script did, the finished
                        // document gets the zoom the reader picked.
                        view?.let(pageZoomSlot::applyNow)
                        view?.let(forceDarkSlot::applyNow)
                        // The jar otherwise reaches disk on its own schedule, and
                        // a sign-in must outlast the app being killed right after.
                        jar.flush()
                        onLoadingChange(false)
                        url?.let {
                            onCurrentUrlChange(it)
                            if (!addressFocused) textInputChange(TextFieldValue(text = addressDisplay(it)))
                        }
                        view?.title?.let { onTitleChange(it) }
                        onCanGoBackChange(view?.canGoBack() == true)
                        onCanGoForwardChange(view?.canGoForward() == true)
                        onPageLoaded()
                        // Older WebViews may never report the first paint: a load
                        // that did not fail has its document in the view here.
                        if (!mainFrameFailed) documentTookPage(view, url)
                        // Automatic translation runs once per document, however
                        // often this callback fires for the same load. A load
                        // that failed has no document to translate: Chromium
                        // can still call this after its error, and the view
                        // then shows the page before it.
                        url?.let {
                            if (!mainFrameFailed && !documentFinished) {
                                documentFinished = true
                                documentLoaded(it)
                            }
                        }

                        // The previous page's color stays until this one has its
                        // own: resetting at the start would flash the default
                        // on every reload. A page without a color drops it here.
                        view?.evaluateJavascript(PAGE_COLOR_SCRIPT) { result ->
                            onSiteThemeColorChange(parseCssColor(result))
                        }
                        view?.evaluateJavascript(SCROLL_BINDING_SCRIPT, null)
                    }

                    // Runs on a WebView thread for every request the page makes.
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        request ?: return null
                        // A private page without its profile gets nothing,
                        // asked before the cache or the network could answer.
                        if (!canLoad) return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        if (BuildConfig.DEBUG) StoreScreenshots.response(request.url)?.let { return it }
                        if (!blocker.shouldBlock(request.url, request.isForMainFrame, request.requestHeaders.orEmpty())) return null
                        return blockedResponse()
                    }

                    // Older WebViews can't add a script at document start; the
                    // cookie banner and page zoom then run once the page is visible.
                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                        super.onPageCommitVisible(view, url)
                        // The destination document is in the page now: the one it
                        // replaced, translation and all, is gone.
                        documentTookPage(view, url)
                        onPageDrawn()
                        // Without document-start support the page keeps its
                        // visible state from here: the destination document has
                        // committed, so the script belongs to the new page and
                        // not the one that is going away.
                        if (!mediaAtDocumentStart) view?.evaluateJavascript(MEDIA_BACKGROUND_SCRIPT, null)
                        if (!consent.atDocumentStart) consent.current?.let { view?.evaluateJavascript(it, null) }
                        if (!pageZoomSlot.atDocumentStart) view?.let(pageZoomSlot::applyNow)
                        if (!desktopViewport.atDocumentStart) view?.let(desktopViewport::applyNow)
                        view?.let(forceDarkSlot::applyNow)
                        // The popup window's document is really here now: its
                        // document-start injection could not reach it.
                        if (popupWindow && view != null) {
                            view.evaluateJavascript(POPUP_WINDOW_SCRIPT, null)
                            view.evaluateJavascript(COSMETIC_SCRIPT, null)
                        }
                        // The upgraded document arrived: its load cannot fail
                        // into the no-HTTPS panel any more.
                        upgradedLoad = null
                    }

                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                        super.onReceivedError(view, request, error)
                        // A failed main-frame load is no load to wait for, and it
                        // put no document in either: what the view still shows
                        // is the page before it, which then keeps its own state.
                        if (request?.isForMainFrame == true) {
                            navigationInFlight = false
                            mainFrameFailed = true
                        }
                        if (request?.isForMainFrame != true || error == null) return
                        // A failed load ends the pull's wait just like a finished one.
                        page.finishRefresh()
                        val kind = pageErrorFor(
                            errorCode = error.errorCode,
                            description = error.description?.toString(),
                            isOnline = hasValidatedNetwork(ctx.getSystemService(ConnectivityManager::class.java)),
                            upgraded = "https".equals(request.url.scheme, ignoreCase = true) &&
                                PageTitle.sameDocument(request.url.toString(), upgradedLoad),
                        ) ?: return
                        loadFailed(kind, request.url.toString())
                    }

                    // The default cancels the load and shows nothing. Cancel too,
                    // and explain it when the page itself is the bad one. A host
                    // the reader chose to go past loads with their own answer,
                    // but only while it presents the certificate they accepted.
                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                        val url = error?.url
                        val host = url?.let(::pageHost)
                        val fingerprint = sslCertificateFingerprint(error?.certificate)
                        if (host != null && fingerprint != null &&
                            certificateExceptions.isCertificateTrusted(host, fingerprint)
                        ) {
                            handler?.proceed()
                            // Chromium remembers an accepted certificate for the
                            // whole app. A private page's answer must not outlive
                            // it, so the table goes once the load is on its way;
                            // this page's own in-memory answer still applies.
                            if (isPrivate) {
                                view?.postDelayed({ view.clearSslPreferences() }, 1_500)
                            }
                            return
                        }
                        // The insecure page is about to show: keep the certificate
                        // it presented, so accepting it stores that one and not
                        // another the same host might serve later.
                        if (host != null && fingerprint != null) {
                            certificateExceptions.rememberPresentedCertificate(host, fingerprint)
                        }
                        handler?.cancel()
                        // A load that never finished cannot put a no-cache
                        // decision back (see `onPageFinished`).
                        view?.settings?.let { settings ->
                            if (!settings.blockNetworkLoads &&
                                settings.cacheMode == WebSettings.LOAD_NO_CACHE
                            ) {
                                settings.cacheMode = WebSettings.LOAD_DEFAULT
                            }
                        }
                        url ?: return
                        if (isPageCertificateError(url, listOf(view?.url, mainFrameRequest))) {
                            // Only the page's own certificate ends its load; a
                            // failed image or script leaves it loading.
                            navigationInFlight = false
                            mainFrameFailed = true
                            page.finishRefresh()
                            loadFailed(BrowserPageError.INSECURE, url)
                        }
                    }

                    override fun onReceivedHttpAuthRequest(
                        view: WebView?,
                        handler: HttpAuthHandler?,
                        host: String?,
                        realm: String?,
                    ) {
                        handler ?: return
                        requests.httpLogin(
                            BrowserPrompt.HttpLogin(
                                host = host.orEmpty(),
                                proceed = { user, password -> handler.proceed(user, password) },
                                cancel = { handler.cancel() },
                            ),
                        )
                    }

                    // Without this the whole app dies with the page's renderer.
                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        page.finishRefresh()
                        rendererGone(view?.url)
                        return true
                    }

                    // Single-page apps change the URL without a page load.
                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        if (url == null) return
                        onCurrentUrlChange(url)
                        if (!addressFocused) textInputChange(TextFieldValue(text = addressDisplay(url)))
                        // A new view inside the same document may show a different
                        // header: read the colour now and once more after it has
                        // drawn, as the iOS driver does on an address change.
                        // A page still loading has no colour yet: the stored one
                        // stays rather than flashing the default.
                        view?.let { v ->
                            val readColor = {
                                v.evaluateJavascript(PAGE_COLOR_SCRIPT) { result ->
                                    parseCssColor(result)?.let(onSiteThemeColorChange)
                                }
                            }
                            readColor()
                            v.postDelayed(readColor, 350)
                        }
                        onCanGoBackChange(view?.canGoBack() == true)
                        onCanGoForwardChange(view?.canGoForward() == true)
                        // A new view inside the same document: the document
                        // already finished, so this is a route, not a load.
                        if (documentFinished) {
                            // A back or forward step can put a document back on
                            // screen with no commit callback: Chromium keeps it
                            // in its back/forward cache and only this history
                            // update announces it. Its own certificate decides
                            // the bar's warning, read here as at any commit; a
                            // route inside the same document reads the one it
                            // already has and changes nothing.
                            val certificateException = documentUsesCertificateException(
                                view,
                                url,
                                certificateExceptions,
                            )
                            if (certificateException != reportedDocumentCertificateException) {
                                reportedDocumentCertificateException = certificateException
                                documentCommitted(certificateException)
                            }
                            routeChange(url)
                        }
                    }

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        if (view == null || request == null) return false
                        if (request.isForMainFrame) mainFrameRequest = request.url.toString()
                        val action = browserLinkAction(
                            scheme = request.url.scheme,
                            hasGesture = request.hasGesture(),
                            isMainFrame = request.isForMainFrame,
                            askBeforeApps = BrowserSettings.askBeforeOpeningApps(ctx),
                        )
                        return when (action) {
                            BrowserLinkAction.OPEN_NOW -> {
                                openAppNow(request.url)
                                true
                            }
                            BrowserLinkAction.ASK -> {
                                askForApp(request.url)
                                true
                            }
                            BrowserLinkAction.BLOCK -> true
                            BrowserLinkAction.LOAD_IN_WEBVIEW -> {
                                val now = SystemClock.uptimeMillis()
                                if (request.isForMainFrame && request.hasGesture()) linkTapAt = now
                                val tapped = request.hasGesture() ||
                                    (request.isForMainFrame && linkTapAt > 0 && now - linkTapAt < TAP_CHAIN_MS)
                                if (handOffToApp(view.url, request.url, tapped, request.isForMainFrame)) {
                                    return true
                                }
                                // A page sending the tab to another site on its
                                // own, after it has settled and without a touch,
                                // is a redirect the reader didn't ask for.
                                val redirect = request.isForMainFrame &&
                                    !request.isRedirect &&
                                    !request.hasGesture() &&
                                    (request.url.scheme == "http" || request.url.scheme == "https") &&
                                    PopupBlocking.blocksRedirect(
                                        fromUrl = view.url,
                                        toUrl = request.url.toString(),
                                        navigationInFlight = navigationInFlight,
                                        pageFinishedAt = pageFinishedAt,
                                        lastTouchAt = lastTouchAt,
                                        appLoadAt = AppLoadClock.at(view),
                                        now = SystemClock.uptimeMillis(),
                                    )
                                if (redirect) {
                                    blockedRedirect(request.url.toString())
                                    true
                                } else {
                                    // Tracking parameters, redirect links and AMP
                                    // viewers come off before the page loads; the
                                    // cleaned address is upgraded to HTTPS on its way.
                                    val cleaned = if (request.isForMainFrame && request.method == "GET") {
                                        linkCleaner.cleaned(request.url.toString(), cleaningAllowed(view.url))
                                    } else {
                                        null
                                    }
                                    // A link or redirect to an http:// page; a POST can't be replayed, and stays.
                                    val secure = if (cleaned == null && request.isForMainFrame && request.method == "GET") {
                                        httpsUpgrade(request.url.toString())
                                    } else {
                                        null
                                    }
                                    // A redirect link the page followed on its own is
                                    // judged by where it leads, as if the page went there.
                                    val cleanedRedirect = cleaned != null &&
                                        !request.isRedirect &&
                                        !request.hasGesture() &&
                                        PopupBlocking.blocksRedirect(
                                            fromUrl = view.url,
                                            toUrl = cleaned,
                                            navigationInFlight = navigationInFlight,
                                            pageFinishedAt = pageFinishedAt,
                                            lastTouchAt = lastTouchAt,
                                            appLoadAt = AppLoadClock.at(view),
                                            now = SystemClock.uptimeMillis(),
                                        )
                                    if (cleaned != null && cleanedRedirect) {
                                        linkCleaner.forget()
                                        blockedRedirect(cleaned)
                                        true
                                    } else if (cleaned != null) {
                                        view.loadUrl(cleaned)
                                        true
                                    } else if (secure != null) {
                                        view.loadUrl(secure)
                                        true
                                    } else {
                                        false
                                    }
                                }
                            }
                        }
                    }
                }
                // The WebView has no download UI of its own. The page's own
                // downloads ask the reader first; the page's question queue owns
                // the answer, so it can wait behind the page's other questions.
                setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                    if (url.isNullOrEmpty()) return@setDownloadListener
                    requests.askDownload(
                        this,
                        BrowserDownload(
                            url,
                            userAgent,
                            contentDisposition,
                            mimeType,
                            referer = downloadReferrer(this.url, url),
                            cookies = if (isPrivate) PrivateBrowsing.cookies(this) else null,
                        ),
                    )
                }
                webChromeClient = object : WebChromeClient() {
                    // The fallback answer for a preview: alert is acknowledged,
                    // confirm is false, prompt is null, and leaving is allowed.
                    // The normal browser keeps its native dialogs.
                    override fun onJsAlert(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        result: JsResult?,
                    ): Boolean {
                        if (!answerJavaScriptDialogsInline) return super.onJsAlert(view, url, message, result)
                        result?.confirm()
                        return true
                    }

                    override fun onJsConfirm(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        result: JsResult?,
                    ): Boolean {
                        if (!answerJavaScriptDialogsInline) return super.onJsConfirm(view, url, message, result)
                        result?.cancel()
                        return true
                    }

                    override fun onJsPrompt(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        defaultValue: String?,
                        result: JsPromptResult?,
                    ): Boolean {
                        if (!answerJavaScriptDialogsInline) {
                            return super.onJsPrompt(view, url, message, defaultValue, result)
                        }
                        result?.cancel()
                        return true
                    }

                    override fun onJsBeforeUnload(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        result: JsResult?,
                    ): Boolean {
                        if (!answerJavaScriptDialogsInline) {
                            return super.onJsBeforeUnload(view, url, message, result)
                        }
                        result?.confirm()
                        return true
                    }

                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgressChange(newProgress / 100f)
                    }

                    override fun onReceivedTitle(view: WebView?, title: String?) {
                        title?.let { onTitleChange(it) }
                        view?.let { BackgroundPlayback.titleChanged(it) }
                    }

                    override fun onCreateWindow(
                        view: WebView,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: Message,
                    ): Boolean {
                        // The report decides both the address and whether the
                        // window is sized, read from the same `window.open`.
                        // The window's first decision consumes it.
                        val report = popupWindows.take(SystemClock.uptimeMillis())
                        val hit = view.hitTestResult
                        val anchor = when (hit.type) {
                            // An anchor's `extra` is the address, an image
                            // link's is the image source: its href is asked
                            // for.
                            WebView.HitTestResult.SRC_ANCHOR_TYPE -> hit.extra?.trim()?.takeIf { it.isNotEmpty() }
                            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> focusedNodeHref(view)
                            else -> null
                        }
                        // A tapped link is a window the reader asked for, but
                        // only when the window is that very link: a script that
                        // rides a tap to another address is a popup. A typed
                        // `target=_blank` anchor makes no report, so it opens.
                        val tapped = isUserGesture && (
                            hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                                hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                            )
                        val linkTapped = tapped && PopupBlocking.tapOpens(report?.url, anchor)
                        // A page's own window is not refused for having no
                        // tap: the same-site, sized and blank rules keep it, and
                        // a cross-site popup gets the notice that opens it
                        // anyway instead of vanishing.
                        val target = report?.url
                        when (
                            PopupBlocking.windowDecision(
                                isUserGesture = isUserGesture,
                                linkTapped = linkTapped,
                                reported = report != null,
                                fromUrl = view.url,
                                toUrl = target,
                                sized = report?.sized == true,
                            )
                        ) {
                            PopupWindowDecision.BLOCK -> {
                                if (target != null) blockedPopup(target)
                                return false
                            }
                            PopupWindowDecision.DROP -> return false
                            PopupWindowDecision.OPEN -> Unit
                        }
                        // A popup aimed at another app's scheme goes to that app,
                        // never into a window we cannot render. A mail, dialer or
                        // messages scheme goes at once; anything else is confirmed.
                        if (tapped && hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
                            val extra = hit.extra?.trim().orEmpty()
                            if (extra.isNotEmpty() && !loadsInWebView(extra)) {
                                val uri = Uri.parse(extra)
                                val ask = BrowserSettings.askBeforeOpeningApps(ctx)
                                when (browserLinkAction(uri.scheme, hasGesture = true, isMainFrame = true, askBeforeApps = ask)) {
                                    BrowserLinkAction.OPEN_NOW -> openAppNow(uri)
                                    BrowserLinkAction.ASK -> askForApp(uri)
                                    else -> Unit
                                }
                                return true
                            }
                        }
                        // A tapped `target=_blank` link to an app's site goes to
                        // that app instead of a new window, as in the same tab.
                        // When the reader is asked first, the question goes on
                        // the window's own page: on this one it would sit behind
                        // the page that replaces it.
                        if (linkTapped && anchor != null && sameTabUrl(anchor) != null) {
                            val uri = Uri.parse(anchor)
                            when (appLinkAction(view.url, uri, hasGesture = true, isMainFrame = true)) {
                                BrowserLinkAction.ASK -> {
                                    openPopup(resultMsg, AppOffer(nonBrowserAppLabel(ctx, uri), uri))
                                    return true
                                }
                                BrowserLinkAction.OPEN_NOW -> {
                                    // The app has it: no window to open. When it
                                    // cannot take it, the link opens here as usual.
                                    if (openURLInApp(ctx, uri)) return false
                                }
                                else -> Unit
                            }
                        }
                        // A real window: the page keeps its `window.opener`, and a
                        // blank popup can still be given its address afterwards.
                        // The message is answered by the new page's WebView.
                        openPopup(resultMsg, null)
                        return true
                    }

                    override fun onCloseWindow(window: WebView?) {
                        closeWindow()
                    }

                    override fun onPermissionRequest(request: PermissionRequest) {
                        val kinds = sitePermissionsFor(request.resources)
                        if (kinds.isEmpty()) {
                            request.deny()
                            return
                        }
                        val resources = grantableResources(request.resources)
                        requests.askPermission(kinds, request.origin.host.orEmpty()) { granted ->
                            if (granted) request.grant(resources) else request.deny()
                        }
                    }

                    override fun onGeolocationPermissionsShowPrompt(
                        origin: String?,
                        callback: GeolocationPermissions.Callback?,
                    ) {
                        origin ?: return
                        callback ?: return
                        val host = Uri.parse(origin).host.orEmpty()
                        // Not retained: the browser's own answers are the only record.
                        requests.askPermission(listOf(SitePermission.LOCATION), host) { granted ->
                            callback.invoke(origin, granted, false)
                        }
                    }

                    override fun onShowFileChooser(
                        webView: WebView?,
                        filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?,
                    ): Boolean {
                        filePathCallback ?: return false
                        fileChooserParams ?: return false
                        return requests.chooseFiles(filePathCallback, fileChooserParams)
                    }

                    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                        view ?: return
                        callback ?: return
                        requests.showFullscreen(view, callback)
                        BackgroundPlayback.fullscreenStarted(webView)
                    }

                    override fun onHideCustomView() {
                        BackgroundPlayback.fullscreenEnded(webView)
                        requests.hideFullscreen()
                    }
                }

                // The press answers with one buzz of its own (the caller's):
                // a handled long click would add the view's on top.
                isHapticFeedbackEnabled = false
                setOnLongClickListener {
                    val hit = webView.hitTestResult
                    // An image link's link is not in the hit test: the page
                    // names it, asked here before the press is answered. The
                    // answer comes at once, so the menu is known now and a
                    // press with nothing to show is left to the page instead
                    // of being swallowed while the answer arrives.
                    val linkOfImage = if (hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                        focusedNodeHref(webView)
                    } else {
                        null
                    }
                    // A link under the finger opens the link menu: the peek card
                    // when previews are on, the plain link actions when they are
                    // off; the WebView's own text menu never comes up for it. An
                    // image link carries link and image together, whatever the
                    // previews setting: the menu never changes, only which of
                    // its actions can act. Null when neither side has an action,
                    // and no empty menu opens.
                    val menu = longPressMenu(hit.type, hit.extra, linkOfImage)
                        ?: return@setOnLongClickListener false
                    hitLongPress(menu, lastTouchInWindow)
                    true
                }

                setFindListener { active, total, _ -> onFindResult(active, total) }

                // The page translation script asks for text here. Only the main
                // frame speaks for the page, and only while it has a run: the
                // translator drops anything else.
                if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    WebViewCompat.addWebMessageListener(
                        this,
                        TRANSLATION_BRIDGE_NAME,
                        setOf("*"),
                        object : WebViewCompat.WebMessageListener {
                            override fun onPostMessage(
                                view: WebView,
                                message: WebMessageCompat,
                                sourceOrigin: Uri,
                                isMainFrame: Boolean,
                                replyProxy: JavaScriptReplyProxy,
                            ) {
                                if (!isMainFrame) return
                                // Only text: an ArrayBuffer reply has no data
                                // string, and reading it would throw.
                                if (message.type != WebMessageCompat.TYPE_STRING) return
                                message.data?.let(translationMessage)
                            }
                        },
                    )
                }

                // Before the first load, which happens ahead of `update`: the
                // first document already has the zoom and, in desktop mode, the
                // desktop user agent and viewport, so it never loads twice.
                consent.sync(this, blocker, consentBundle, runNow = false)
                forceDarkSlot.sync(this, forceDark, forceDarkActive)
                pageZoomSlot.sync(this, pageZoom)
                desktopViewport.sync(this, desktopSite)
                val stockUserAgent = tag as? String
                if (desktopSite && stockUserAgent != null) {
                    settings.userAgentString = DesktopUserAgent
                }
                val loadTarget = formatBrowserInput(initialUrl ?: "")
                if (!canLoad) {
                    // Nothing: see above.
                } else if (popup != null) {
                    (popup.obj as? WebView.WebViewTransport)?.webView = this
                    popup.sendToTarget()
                    // The window's own contents are in now, and its first
                    // document may already have started: bind the scripts to
                    // them too, and the client injects both by hand as each of
                    // its documents starts (the scripts run once per document).
                    installPageScripts(this)
                } else {
                    val restored = history != null && restoreState(history) != null
                    if (!restored && wakeLoad == null && loadTarget.isNotEmpty()) {
                        if (isWebScheme(Uri.parse(loadTarget).scheme)) {
                            AppLoadClock.mark(this)
                            loadUrl(loadTarget)
                        } else if (!openURLExternally(ctx, Uri.parse(loadTarget))) {
                            // A saved or shared address that names another app's scheme.
                            post { linkUnavailable() }
                        }
                    }
                    // A link chosen while the page slept comes after what it was
                    // showing: one more entry, as an awake loadUrl would leave.
                    wakeLoad?.let(::loadUrl)
                }
            }
            onWebViewCreated(webView)
            page
        },
        update = { page ->
            val view = page.webView
            // With a sheet or a panel over the page, a pull belongs to that.
            page.isEnabled = pullToRefreshEnabled
            // The indicator sits on the page: its tint follows the page's own
            // colour instead of the app's, so it stays visible on white.
            page.setRefreshColors(
                circle = (pageThemeColor ?: zen.background).toArgb(),
                arrow = pullRefreshTint(pageThemeColor).toArgb(),
            )
            pageZoomSlot.sync(view, pageZoom)
            consent.sync(view, blocker, consentBundle, runNow = false)
            forceDarkSlot.sync(view, forceDark, forceDarkActive)
            if (blockingReload != consent.handledReload) {
                consent.handledReload = blockingReload
                // A page that came from a cleaned link, now without tracker
                // blocking: the link loads as it was instead.
                val original = linkCleaner.original(view.url, blocker.showingOriginal, cleaningAllowed(view.url))
                if (original != null) {
                    if (blocker.showingOriginal) blocker.restoreOriginal(original)
                    view.loadUrl(original)
                } else {
                    view.reload()
                }
            }
            // Before the reload below, so the desktop page starts with it.
            desktopViewport.sync(view, desktopSite)
            val defaultUserAgent = view.tag as? String
            val desired = if (desktopSite) DesktopUserAgent else defaultUserAgent
            if (desired != null && view.settings.userAgentString != desired) {
                view.settings.userAgentString = desired
                view.reload()
            }
        },
        modifier = Modifier.fillMaxSize(),
        // Stop audio, video and timers when the browser closes.
        onRelease = { page ->
            val web = page.webView
            webViewReleased(web)
            BackgroundPlayback.released(web)
            web.stopLoading()
            web.destroy()
        },
    )
}

/**
 * The page's WebView inside the platform's pull-to-refresh indicator.
 *
 * A WebView scrolls its content itself and never says whether it can scroll
 * up. The page answers that over the scroll bridge, but only after the touch
 * has started: the layout first asks while it hands the touch down to itself,
 * and the page's `touchstart` listener answers once the WebView has seen that
 * same event. So the down is let through at the top of the document, which is
 * where the layout records the pointer and the offset the pull is measured
 * from; every move after it waits for the page's answer. A move that arrives
 * before the answer is ignored, and the next one after it starts the pull. A
 * pull therefore only refreshes at the document's very top and never inside a
 * map, a chat list or any other element that scrolls on its own.
 */
internal class BrowserPullRefresh(context: Context) : SwipeRefreshLayout(context) {
    lateinit var webView: WebView

    /** Whether the page allowed the touch under way to pull. It is reset at every touch down. */
    @Volatile
    var pageAllowsPull = false

    /** The page's own touch, for the popup and redirect rules. */
    var onPageTouch: (() -> Unit)? = null

    /**
     * Whether the event being intercepted right now is the one that starts a
     * touch. Set only around the call that hands that event to the layout.
     */
    private var interceptingDown = false

    private val endRefresh = Runnable { isRefreshing = false }
    private var circleColor: Int? = null
    private var arrowColor: Int? = null

    init {
        setOnChildScrollUpCallback { _, _ ->
            childCanScrollUp(
                isDownEvent = interceptingDown,
                scrollY = webView.scrollY,
                pageAllowsPull = pageAllowsPull,
            )
        }
    }

    /** A pull started a load: the indicator goes when it ends, or after ten seconds. */
    fun beginRefreshTimeout() {
        removeCallbacks(endRefresh)
        postDelayed(endRefresh, REFRESH_TIMEOUT_MS)
    }

    /** The page finished or failed: nothing is left to wait for. */
    fun finishRefresh() {
        removeCallbacks(endRefresh)
        if (isRefreshing) isRefreshing = false
    }

    fun setRefreshColors(circle: Int, arrow: Int) {
        if (circle == circleColor && arrow == arrowColor) return
        circleColor = circle
        arrowColor = arrow
        setProgressBackgroundColorSchemeColor(circle)
        setColorSchemeColors(arrow)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        // The page has to allow this very touch: a page that allowed the last
        // one says nothing about this one. The reset lands before the layout
        // handles the down, so the answer can only be about the moves.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            pageAllowsPull = false
            interceptingDown = true
            onPageTouch?.invoke()
        }
        return try {
            super.onInterceptTouchEvent(ev)
        } finally {
            // Any other event, a second finger included, waits for the answer.
            interceptingDown = false
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(endRefresh)
        super.onDetachedFromWindow()
    }

    private companion object {
        const val REFRESH_TIMEOUT_MS = 10_000L
    }
}

/**
 * The href of the anchor under the focus, for an image link: its hit test
 * result names the image source in `extra`, not the address the image opens.
 * Null when the web view can't name the node, and the caller falls back to
 * treating the window like any other.
 */
private fun focusedNodeHref(view: WebView): String? {
    // The message needs a handler on the main looper: the web view answers
    // through it, and this runs on the main thread.
    val message = Message.obtain(Handler(Looper.getMainLooper()))
    view.requestFocusNodeHref(message)
    return message.data?.getString("url")?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Whether the page inside the pull layout can still scroll up.
 *
 * The layout asks this before it looks at the event itself, and an answer of
 * true drops the touch before the pointer is recorded. [isDownEvent] is the
 * event that starts a touch: the page's `touchstart` listener has not answered
 * yet, so only the document's own position may keep the layout from recording
 * the touch. Every event after it follows the page's permission: a pull starts
 * only at the document's top ([scrollY] is 0) and only when the page allowed
 * the touch.
 */
internal fun childCanScrollUp(
    isDownEvent: Boolean,
    scrollY: Int,
    pageAllowsPull: Boolean,
): Boolean = if (isDownEvent) {
    scrollY > 0
} else {
    !(pageAllowsPull && scrollY == 0)
}

/**
 * The colour at the page's top edge, the way Safari picks its tint:
 * `theme-color` is ignored, since a site's brand colour often has nothing to
 * do with what the page shows. Three points along the top edge are sampled,
 * each walking up to the first element with a solid background; when two
 * agree, that is the colour. Otherwise the body's or the document's own
 * background, else the page's canvas colour, which follows its own
 * `color-scheme`. Every CSS colour form is read through a one-pixel canvas.
 * Null while the page is still loading.
 *
 * iOS port: `MiniBrowserWebDriver.pageColorScript` in `Browser/MiniBrowserWebDriver.swift`.
 */
internal val PAGE_COLOR_SCRIPT = """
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
""".trimIndent()

/** Receives the page's scroll offset and pull permission. Called on a WebView thread. */
private class ScrollBridge(
    private val onScroll: (scrollY: Int, userDriven: Boolean) -> Unit,
    private val onPull: (Boolean) -> Unit,
) {
    @JavascriptInterface
    fun update(scrollY: Int) = onScroll(scrollY, true)

    /**
     * An offset the reader's own scrolling did not move: a back or a forward
     * puts the previous page at its old offset before any finger is on it, and
     * a page's own `scrollTo` is not the reader either. Those offsets are the
     * baseline from here on.
     */
    @JavascriptInterface
    fun sync(scrollY: Int) = onScroll(scrollY, false)

    @JavascriptInterface
    fun pull(allowed: Boolean) = onPull(allowed)
}

/** What one scroll event does to the browser bar. */
internal enum class BarScrollDecision { KEEP, SHOW, HIDE }

/** A bar decision, with the downward travel to carry into the next event. */
internal data class BarScrollStep(val decision: BarScrollDecision, val downRun: Int)

/**
 * The bar's hide-on-scroll rule.
 *
 * Only the reader's own scrolling may tuck the bar away: a back or a forward
 * puts the previous page back at its old offset without a finger, and that
 * move must leave the bar alone. A move without a finger only becomes the new
 * baseline.
 *
 * iOS port: `MiniBrowserBarScroll.decision` in `Browser/MiniBrowserModel.swift`.
 */
internal fun barScrollStep(
    delta: Int,
    scrollY: Int,
    downRun: Int,
    userDriven: Boolean,
): BarScrollStep {
    if (!userDriven) return BarScrollStep(BarScrollDecision.KEEP, 0)
    // A short page, or the top of a long one, always keeps the bar.
    if (scrollY <= 40) return BarScrollStep(BarScrollDecision.SHOW, 0)
    if (delta > 0) {
        val run = downRun + delta
        return if (run > 24 && scrollY > 80) {
            BarScrollStep(BarScrollDecision.HIDE, run)
        } else {
            BarScrollStep(BarScrollDecision.KEEP, run)
        }
    }
    if (delta < -2) return BarScrollStep(BarScrollDecision.SHOW, 0)
    return BarScrollStep(BarScrollDecision.KEEP, downRun)
}

/**
 * The pull-to-refresh spinner's tint over a page of [pageColor]: dark on a
 * light page, light on a dark one, and a mid grey when the page's own colour
 * is not known, so it stays visible on white and on black.
 *
 * iOS port: `MiniBrowserRefresh.spinnerTint(pageIsDark:)` in
 * `Browser/MiniBrowserModel.swift`.
 */
internal fun pullRefreshTint(pageColor: Color?): Color = when {
    pageColor == null -> Color(0.55f, 0.55f, 0.55f)
    pageColor.luminance() < 0.5f -> Color(0.92f, 0.92f, 0.92f)
    else -> Color(0.22f, 0.22f, 0.22f)
}

private const val SCROLL_BRIDGE_NAME = "ZenScroll"
private const val POPUP_BRIDGE_NAME = "ZenPopup"
private const val COSMETIC_BRIDGE_NAME = "ZenCosmetic"

/** The page translation script's `window.zTranslate`, and the listener's name. */
private const val TRANSLATION_BRIDGE_NAME = "zTranslate"

/**
 * Binds the page's scroll offset and its pull permission to the bridge once
 * per document. A pull is allowed only at the document's own top, with no
 * scroller under the finger that scrolls or keeps its overscroll, and no
 * overscroll claimed by the page.
 */
private const val SCROLL_BINDING_SCRIPT = """
    (function() {
      if (window.__zenScrollBound) return;
      window.__zenScrollBound = true;
      // Only the reader's own gesture may hide the bar. A back or a forward
      // puts the previous page back at its old offset without a finger, and so
      // does a page's own `scrollTo`: those offsets are the baseline instead.
      var active = false;
      var idle = 0;
      // Momentum keeps the page scrolling after the finger lifts. That is still
      // the reader, until the page has been quiet for a moment.
      function keepActive() {
        active = true;
        clearTimeout(idle);
        idle = setTimeout(function() { active = false; }, 150);
      }
      window.addEventListener('scroll', function() {
        var y = Math.round(window.scrollY);
        if (active) {
          keepActive();
          try { ZenScroll.update(y); } catch (e) {}
        } else {
          try { ZenScroll.sync(y); } catch (e) {}
        }
      }, { passive: true });

      function overscrollAllows(style) {
        var value = style.overscrollBehaviorY || style.getPropertyValue('overscroll-behavior-y');
        return value !== 'contain' && value !== 'none';
      }

      function mayPull(target) {
        if (window.scrollY > 0) return false;
        // A map, a chat list or a web app scrolls inside an element of its own;
        // pulling there belongs to that element, not to the page.
        for (var node = target; node && node !== document.documentElement; node = node.parentNode) {
          if (node.nodeType !== 1) continue;
          var style = getComputedStyle(node);
          var scrollable = (style.overflowY === 'auto' || style.overflowY === 'scroll') &&
            node.scrollHeight > node.clientHeight;
          if (!scrollable) continue;
          // A panel that keeps its overscroll to itself never hands the pull
          // to the page, even while it sits at its own top.
          if (!overscrollAllows(style)) return false;
          if (node.scrollTop > 0) return false;
        }
        if (!overscrollAllows(getComputedStyle(document.documentElement))) return false;
        if (document.body && !overscrollAllows(getComputedStyle(document.body))) return false;
        return true;
      }

      document.addEventListener('touchstart', function(event) {
        try {
          keepActive();
          ZenScroll.sync(Math.round(window.scrollY));
          ZenScroll.pull(mayPull(event.target));
        } catch (e) {}
      }, { passive: true, capture: true });

      document.addEventListener('touchmove', function() {
        try { keepActive(); } catch (e) {}
      }, { passive: true, capture: true });

      document.addEventListener('touchend', function() {
        // The lift itself may start a momentum scroll: it stays the reader's
        // until that goes quiet.
        if (active) keepActive();
      }, { passive: true, capture: true });

      document.addEventListener('touchcancel', function() {
        if (active) keepActive();
      }, { passive: true, capture: true });
    })()
"""

internal fun addressDisplay(url: String): String {
    val host = runCatching { Uri.parse(url).host?.removePrefix("www.") }.getOrNull()
    return if (!host.isNullOrEmpty()) host else url
}

/**
 * The cookie banner script added to every document the WebView loads. Swapped
 * whenever the switches change, so a site turned off stops getting it.
 */
private class ConsentScriptSlot(var handledReload: Int) {
    private var handler: ScriptHandler? = null
    private var key: Pair<ContentBlockingSettings, String?>? = null

    /** The script for the switches last synced, or null for none. */
    var current: String? = null
        private set

    val atDocumentStart: Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /**
     * Hands the current switches to [blocker] and swaps the script when they
     * changed. Read from [ContentBlocking] rather than Compose state, which can
     * lag a frame behind a switch the user just changed. [runNow] also runs a
     * changed script in the document that has already started.
     */
    fun sync(view: WebView, blocker: PageBlocker, bundle: String?, runNow: Boolean) {
        val settings = ContentBlocking.settings.value
        blocker.settings = settings
        val wanted = settings to blocker.originalHost
        if (wanted == key) return
        key = wanted
        current = blocker.consentScript(bundle, settings)
        if (atDocumentStart) {
            handler?.remove()
            handler = current?.let { WebViewCompat.addDocumentStartJavaScript(view, it, setOf("*")) }
        }
        if (runNow) current?.let { view.evaluateJavascript(it, null) }
    }
}

/**
 * Page zoom for the mini browser. CSS `zoom` on the root element is the one
 * thing that reflows the way a browser's page zoom does: the layout viewport
 * narrows, text wraps earlier, images scale with it and nothing runs off the
 * screen. `WebSettings.textZoom` is no substitute - it grows fonts only and
 * leaves images and spacing at their size.
 *
 * iOS port: `PageZoomScript.source(for:)` in `Browser/MiniBrowserModel.swift`
 * builds the same function.
 */
internal object PageZoomScript {
    /** True when the zoom is 100%: the page keeps its own layout. */
    fun isIdentity(zoom: Float): Boolean = kotlin.math.abs(zoom - MiniBrowserZoom.default) <= 0.001f

    /** Applies [zoom] (1.0 = 100%) to the document that is already loaded. */
    fun source(zoom: Float): String {
        val body = if (isIdentity(zoom)) {
            "root.style.removeProperty('zoom');"
        } else {
            "root.style.zoom = '${String.format(Locale.US, "%.2f", zoom)}';"
        }
        return """
            (function () {
              // Only the top document: an embedded frame is already scaled with
              // its parent's layout, and zooming it again would double the size.
              try {
                if (window.self !== window.top) return;
              } catch (e) {
                return;
              }
              function apply() {
                var root = document.documentElement;
                if (!root) return;
                $body
              }
              if (document.documentElement) apply();
              else document.addEventListener('DOMContentLoaded', apply, false);
            })()
        """.trimIndent()
    }
}

/**
 * "Request Desktop Site" for pages that size themselves to the screen. The
 * desktop user agent alone leaves `<meta name="viewport"
 * content="width=device-width">` in charge, so a responsive site still lays
 * out at phone width and shows its mobile version. Chrome lays such pages out
 * at a desktop width instead; this script does the same by rewriting the
 * page's viewport tags to that width, also when a script adds or changes one
 * later. Pages without a viewport tag already get the WebView's wide viewport.
 *
 * iOS port: `DesktopViewportScript` in `Browser/DesktopViewportScript.swift`
 * builds the same script.
 */
internal object DesktopViewportScript {
    /** Chrome's and Safari's layout width for a desktop page on a phone. */
    const val WIDTH = 980

    val source: String = """
        (function () {
          // Only the top document: a frame is laid out inside its parent's width.
          try {
            if (window.self !== window.top) return;
          } catch (e) {
            return;
          }
          var wanted = 'width=$WIDTH';
          function fix() {
            var tags = document.querySelectorAll('meta[name="viewport" i]');
            for (var i = 0; i < tags.length; i++) {
              if (tags[i].getAttribute('content') !== wanted) tags[i].setAttribute('content', wanted);
            }
          }
          fix();
          new MutationObserver(function (records) {
            for (var i = 0; i < records.length; i++) {
              var record = records[i];
              if (record.type === 'attributes') {
                if (record.target.nodeName === 'META') return fix();
                continue;
              }
              for (var j = 0; j < record.addedNodes.length; j++) {
                var node = record.addedNodes[j];
                // A whole head or fragment comes in as one node, its tags inside.
                if (node.nodeName === 'META' || (node.querySelector && node.querySelector('meta'))) return fix();
              }
            }
          }).observe(document, { childList: true, subtree: true, attributes: true, attributeFilter: ['content', 'name'] });
        })()
    """.trimIndent()
}

/**
 * The desktop viewport script, on every document while desktop mode is on.
 * The mode's own reload brings the page back without it when it goes off.
 */
private class DesktopViewportSlot {
    private var handler: ScriptHandler? = null
    private var applied: Boolean? = null

    val atDocumentStart: Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    fun sync(view: WebView, desktopSite: Boolean) {
        if (applied == desktopSite) return
        applied = desktopSite
        if (atDocumentStart) {
            handler?.remove()
            handler = if (desktopSite) {
                WebViewCompat.addDocumentStartJavaScript(view, DesktopViewportScript.source, setOf("*"))
            } else {
                null
            }
        }
    }

    /** For WebViews without document-start scripts: the page that is up. */
    fun applyNow(view: WebView) {
        if (applied == true) view.evaluateJavascript(DesktopViewportScript.source, null)
    }
}

/**
 * The page zoom script added to every document, swapped when the zoom changes
 * so a page that loads while zoomed never paints at 100% first.
 */
private class PageZoomSlot {
    private var handler: ScriptHandler? = null
    private var applied: Float? = null

    val atDocumentStart: Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** Follows the zoom the state asks for. Runs it on the page that is up. */
    fun sync(view: WebView, zoom: Float) {
        val previous = applied
        if (previous != null && kotlin.math.abs(previous - zoom) <= 0.001f) return
        applied = zoom
        if (atDocumentStart) {
            handler?.remove()
            handler = if (PageZoomScript.isIdentity(zoom)) {
                null
            } else {
                WebViewCompat.addDocumentStartJavaScript(view, PageZoomScript.source(zoom), setOf("*"))
            }
        }
        applyNow(view)
    }

    fun applyNow(view: WebView) {
        val zoom = applied ?: return
        view.evaluateJavascript(PageZoomScript.source(zoom), null)
    }
}

/** How long the hops after a tapped link still count as that tap. */
private const val TAP_CHAIN_MS = 3_000L

/**
 * The Dark Reader script on every document while force dark mode is on. A
 * change to the mode, the schedule or the device's own mode reaches the page
 * that is already up without a reload: the library switches in place.
 */
private class ForceDarkSlot {
    private var handler: ScriptHandler? = null
    private var applied: Pair<Boolean, Boolean>? = null

    val atDocumentStart: Boolean = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** Follows (force dark, active for this page). */
    fun sync(view: WebView, forceDark: Boolean, active: Boolean) {
        val wanted = forceDark to active
        val previous = applied
        if (previous == wanted) return
        applied = wanted
        if (atDocumentStart) {
            handler?.remove()
            handler = if (forceDark) {
                WebViewCompat.addDocumentStartJavaScript(
                    view,
                    ForceDarkScript.source(view.context, active),
                    setOf("*"),
                )
            } else {
                null
            }
        }
        // The first state only prepares the next document; after that the
        // page on screen follows at once.
        if (previous != null) toggleNow(view, active)
    }

    /** The page that is up: switch what it has, or install it now. */
    private fun toggleNow(view: WebView, active: Boolean) {
        view.evaluateJavascript(ForceDarkScript.toggle(active)) { result ->
            // A page that loaded before the script was in place has no wrapper.
            if (active && result?.trim('"') == "false") {
                view.evaluateJavascript(ForceDarkScript.source(view.context, true), null)
            }
        }
    }

    /** For WebViews without document-start scripts: the page that is up. */
    fun applyNow(view: WebView) {
        if (atDocumentStart) return
        val (forceDark, active) = applied ?: return
        if (forceDark) view.evaluateJavascript(ForceDarkScript.source(view.context, active), null)
    }
}

/**
 * The SHA-256 of the certificate an SSL error presents, as lowercase hex: the
 * name the reader's answer is pinned to. API levels without
 * `getX509Certificate` hand back the same DER bytes in their saved state.
 */
private fun sslCertificateFingerprint(certificate: SslCertificate?): String? {
    certificate ?: return null
    val encoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        certificate.x509Certificate?.encoded
    } else {
        @Suppress("DEPRECATION")
        SslCertificate.saveState(certificate)?.getByteArray("x509-certificate")
    }
    return encoded?.let(::certificateFingerprint)
}

/**
 * Whether the document in [view] came in under the reader's certificate
 * exception: the certificate its own connection used is the one the reader
 * accepted for its host. Read from the committed page itself, so a reload or a
 * later page Chromium serves from its remembered proceed - with no SSL error
 * to watch - is judged the same as the first load.
 */
private fun documentUsesCertificateException(
    view: WebView?,
    url: String?,
    certificateExceptions: SitePermissionStore,
): Boolean = documentLoadedUnderCertificateException(
    host = (url ?: view?.url)?.let(::pageHost),
    fingerprint = sslCertificateFingerprint(view?.certificate),
    certificateExceptions = certificateExceptions,
)
