package de.kjell.zencompanion.webapp

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import de.kjell.zencompanion.MainActivity
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.ui.AndroidBrowserRepository
import de.kjell.zencompanion.ui.browser.AppLoadClock
import de.kjell.zencompanion.ui.browser.BrowserDefaults
import de.kjell.zencompanion.ui.browser.BrowserDownload
import de.kjell.zencompanion.ui.browser.MiniBrowserViewModel
import de.kjell.zencompanion.ui.browser.PageSession
import de.kjell.zencompanion.ui.browser.downloadReferrer
import de.kjell.zencompanion.ui.browser.translation.PageTranslationFactory
import de.kjell.zencompanion.ui.screens.BrowserActionNoticeBanner
import de.kjell.zencompanion.ui.screens.BrowserErrorExit
import de.kjell.zencompanion.ui.screens.BrowserErrorPanel
import de.kjell.zencompanion.ui.screens.BrowserHitMenu
import de.kjell.zencompanion.ui.screens.BrowserPageError
import de.kjell.zencompanion.ui.screens.BrowserPromptDialogs
import de.kjell.zencompanion.ui.screens.HttpsOnly
import de.kjell.zencompanion.ui.screens.ImageMenu
import de.kjell.zencompanion.ui.screens.LinkMenu
import de.kjell.zencompanion.ui.screens.MiniBrowserWebView
import de.kjell.zencompanion.ui.screens.NoticeBanner
import de.kjell.zencompanion.ui.screens.browserErrorExit
import de.kjell.zencompanion.ui.screens.copyLink
import de.kjell.zencompanion.ui.screens.pageHost
import de.kjell.zencompanion.ui.screens.rememberBrowserPageRequests
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenTheme
import de.kjell.zencompanion.util.Haptics
import kotlinx.coroutines.launch

/**
 * A website added to the Home Screen, in a window and a Recents entry of its
 * own, without the browser's bar. It shares the browser's sign-ins, site
 * answers and blocking; it opens no tabs and writes no history.
 */
class WebAppActivity : ComponentActivity() {
    private lateinit var app: WebApp

    private val page: WebAppPage by viewModels {
        viewModelFactory { initializer { WebAppPage(applicationContext, restoredUrl ?: app.startUrl) } }
    }
    private var restoredUrl: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val launched = webApp(this, intent)
        if (launched == null) {
            finish()
            return
        }
        app = launched
        restoredUrl = savedInstanceState?.getString(STATE_URL)
        enableEdgeToEdge()
        showInRecents()
        setContent {
            ZenTheme {
                WebAppScreen(app = app, session = page.session, onClose = ::finish)
            }
        }
    }

    /** The process can end in the background; the page comes back where it was. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_URL, page.session.viewModel.state.value.currentUrl.ifEmpty { null })
    }

    @Suppress("DEPRECATION")
    private fun showInRecents() {
        setTaskDescription(ActivityManager.TaskDescription(app.name))
        lifecycleScope.launch {
            val icon = FaviconLoader.image(app.startUrl, directURL = null) ?: return@launch
            setTaskDescription(ActivityManager.TaskDescription(app.name, icon))
        }
    }

    companion object {
        private const val STATE_URL = "url"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_SCOPE = "scope"
        private const val EXTRA_DISPLAY = "display"
        private const val EXTRA_THEME = "theme"
        private const val EXTRA_BACKGROUND = "background"

        internal fun intent(context: Context, app: WebApp, name: String): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse(app.startUrl), context, WebAppActivity::class.java)
                .putExtra(EXTRA_NAME, name)
                .putExtra(EXTRA_SCOPE, app.scope)
                .putExtra(EXTRA_DISPLAY, app.display.name)
                .apply {
                    app.themeColor?.let { putExtra(EXTRA_THEME, it) }
                    app.backgroundColor?.let { putExtra(EXTRA_BACKGROUND, it) }
                }

        /**
         * Recents keeps only the address over a restart of the phone; the rest
         * then comes from the Home Screen icon, or from fallbacks once that is gone.
         */
        private fun webApp(context: Context, launched: Intent): WebApp? {
            val startUrl = launched.dataString?.takeIf { pageHost(it) != null } ?: return null
            val intent = if (launched.hasExtra(EXTRA_SCOPE)) launched else pinnedIntent(context, startUrl) ?: launched
            fun color(key: String) = if (intent.hasExtra(key)) intent.getIntExtra(key, 0) else null
            return WebApp(
                name = intent.getStringExtra(EXTRA_NAME) ?: pageHost(startUrl).orEmpty(),
                startUrl = startUrl,
                scope = intent.getStringExtra(EXTRA_SCOPE) ?: originOf(startUrl),
                display = WebAppDisplay.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_DISPLAY) }
                    ?: WebAppDisplay.STANDALONE,
                icons = emptyList(),
                themeColor = color(EXTRA_THEME),
                backgroundColor = color(EXTRA_BACKGROUND),
            )
        }

        private fun pinnedIntent(context: Context, startUrl: String): Intent? = runCatching {
            val id = AddToHomeScreenActivity.shortcutId(startUrl)
            ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                .firstOrNull { it.id == id }
                ?.intent
        }.getOrNull()
    }
}

/** The one page of a web app; it outlives a rebuilt activity, as a browser tab does. */
internal class WebAppPage(context: Context, startUrl: String) : ViewModel() {
    val session: PageSession = PageSession(
        id = "web-app",
        viewModel = MiniBrowserViewModel(
            repository = AndroidBrowserRepository(context),
            initialUrl = startUrl,
            initialTitle = null,
            spaces = emptyList(),
            currentSpaceId = "",
            isSignedIn = { false },
            initialPageZoom = BrowserDefaults.pageDefaults(
                desktopSite = false,
                storedZoomPercent = BrowserSettings.getPageZoom(context),
            ).pageZoom,
        ),
        startUrl = startUrl,
        translationFactory = PageTranslationFactory(context),
        translationScope = viewModelScope,
    )
}

/** `(display-mode: standalone)` asked by script: the WebView itself always answers `browser`. */
private fun displayModeScript(display: WebAppDisplay): String = """
(function () {
  var native = window.matchMedia;
  window.matchMedia = function (query) {
    var mode = /^\s*\(\s*display-mode\s*:\s*([a-z-]+)\s*\)\s*$/i.exec(query);
    if (!mode) return native.call(window, query);
    return native.call(window, mode[1].toLowerCase() === '${display.name.lowercase()}' ? 'all' : 'not all');
  };
})();
"""

@Composable
private fun WebAppScreen(app: WebApp, session: PageSession, onClose: () -> Unit) {
    val context = LocalContext.current
    val zen = LocalZenColors.current
    val viewModel = session.viewModel
    val state by viewModel.state.collectAsState()
    val requests = rememberBrowserPageRequests(pages = null)
    val blockingSettings by ContentBlocking.settings.collectAsState()
    val consentBundle = remember { ContentBlocking.consentScript(context) }
    var hitMenu by remember { mutableStateOf<BrowserHitMenu?>(null) }
    // The browser's settings can change while the app waits in Recents.
    var forceDark by remember { mutableStateOf(BrowserSettings.getForceDark(context)) }
    var forceDarkSchedule by remember { mutableStateOf(BrowserSettings.getForceDarkSchedule(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        forceDark = BrowserSettings.getForceDark(context)
        forceDarkSchedule = BrowserSettings.getForceDarkSchedule(context)
    }

    fun load(url: String) {
        session.webView?.let { view ->
            AppLoadClock.mark(view)
            view.loadUrl(url)
        }
    }

    val placeholder = app.backgroundColor?.let(::Color) ?: zen.background
    val painted = session.paintCount > 0 || state.pageError != null
    val siteColor = state.siteThemeColor?.takeIf { state.pageError == null }
    val ground = when {
        state.pageError != null -> zen.background
        siteColor != null -> siteColor
        else -> app.themeColor?.let(::Color) ?: placeholder
    }
    SystemBars(ground = ground, hidden = app.display == WebAppDisplay.FULLSCREEN, videoFullscreen = requests.isFullscreen)

    BackHandler(enabled = state.canGoBack) {
        val view = session.webView
        val reveals = state.pageError != null &&
            browserErrorExit(view?.url, state.failedUrl, view?.canGoBack() == true) == BrowserErrorExit.REVEAL
        if (reveals) viewModel.revealPage(view?.url.orEmpty()) else view?.goBack()
    }
    BackHandler(enabled = requests.isFullscreen) { requests.exitFullscreen() }

    Column(
        Modifier
            .fillMaxSize()
            .background(ground)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // Another site in the app's window, such as a sign-in page: its address
        // shows, so it cannot pass for the app, and one tap leads back.
        val outside = outsidePage(app.scope, state.currentUrl)
        if (outside != null) {
            OutsideBar(
                host = outside.host,
                onReturn = { session.webView?.returnToApp(app) },
                onOpenInBrowser = outside.webUrl?.let { { context.openInBrowser(it) } },
            )
        }
        // The WebView is see-through: a page without a background of its own
        // stands on this, and the app's start colour is only for the wait.
        Box(Modifier.fillMaxWidth().weight(1f).background(siteColor ?: zen.background)) {
            key(session.webViewGeneration) {
                MiniBrowserWebView(
                    // After a crash it waits for a retry instead.
                    initialUrl = if (state.pageError == BrowserPageError.CRASHED) {
                        null
                    } else {
                        state.currentUrl.ifEmpty { session.startUrl }
                    },
                    certificateExceptions = session.permissions,
                    isAddressFocused = false,
                    desktopSite = false,
                    pageZoom = state.pageZoom,
                    pageThemeColor = state.siteThemeColor,
                    savedHistory = { session.history.also { session.history = null } },
                    takePopup = { null },
                    onWebViewCreated = { view ->
                        session.webView = view
                        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                            WebViewCompat.addDocumentStartJavaScript(
                                view,
                                displayModeScript(app.display),
                                setOf(originOf(app.startUrl).removeSuffix("/")),
                            )
                        }
                    },
                    onWebViewReleased = { view ->
                        if (session.webView === view) {
                            session.dismissPrompts()
                            session.history = Bundle().also(view::saveState)
                            session.webView = null
                            requests.pageLeft(session.id)
                        }
                    },
                    onOpenPopup = { message, _ -> session.openPopupInPlace(message) },
                    onCloseWindow = onClose,
                    onBlockedPopup = { url -> viewModel.onPopupBlocked(url) { load(url) } },
                    onBlockedRedirect = { url -> viewModel.onRedirectBlocked(url) { load(url) } },
                    onExternalAppRequested = viewModel::onExternalAppRequested,
                    onHitLongPress = { menu, _ ->
                        Haptics.perform(context, Haptics.Kind.LONG_PRESS)
                        hitMenu = menu
                    },
                    onLoadingChange = viewModel::onLoadingChange,
                    onPageLoaded = {},
                    onPageDrawn = { session.paintCount++ },
                    onPullRefresh = { session.webView?.reload() },
                    pullToRefreshEnabled = state.pageError == null && !requests.isFullscreen,
                    onSiteThemeColorChange = viewModel::onSiteThemeColorChange,
                    onCurrentUrlChange = viewModel::onCurrentUrlChange,
                    onCanGoBackChange = viewModel::onCanGoBackChange,
                    onCanGoForwardChange = viewModel::onCanGoForwardChange,
                    onTextInputChange = viewModel::onAddressTextChange,
                    onTitleChange = viewModel::onCurrentTitleChange,
                    onProgressChange = viewModel::onProgressChange,
                    onPageStarted = viewModel::clearPageError,
                    onDocumentCommitted = viewModel::onDocumentCommitted,
                    onLoadFailed = viewModel::onPageLoadFailed,
                    onRendererGone = { url ->
                        viewModel.onPageLoadFailed(BrowserPageError.CRASHED, url ?: state.currentUrl)
                        viewModel.onLoadingChange(false)
                        // The new view has no history, so Back leaves the app.
                        viewModel.onCanGoBackChange(false)
                        session.dismissPrompts()
                        requests.pageLeft(session.id)
                        session.webView = null
                        session.webViewGeneration++
                    },
                    onLinkUnavailable = viewModel::onLinkUnavailable,
                    requests = remember(session, requests) { requests.forSession(session) },
                    onScrollChange = { _, _ -> },
                    onFindResult = { _, _ -> },
                    blocker = session.blocker,
                    consentBundle = consentBundle,
                    blockingSettings = blockingSettings,
                    blockingReload = session.blockingReload,
                    forceDark = forceDark,
                    forceDarkSchedule = forceDarkSchedule,
                )
            }
            if (!painted) Box(Modifier.matchParentSize().background(placeholder))
            state.pageError?.let { error ->
                BrowserErrorPanel(
                    error = error,
                    host = pageHost(state.failedUrl).orEmpty(),
                    isLoading = state.isLoading,
                    onRetry = {
                        val target = state.failedUrl
                        if (error == BrowserPageError.CRASHED) viewModel.clearPageError()
                        load(target)
                    },
                    onVisitAnyway = {
                        val target = state.failedUrl
                        if (error == BrowserPageError.HTTPS_UNAVAILABLE) {
                            pageHost(target)?.let(HttpsOnly::allow)
                            HttpsOnly.downgrade(target)?.let(::load)
                        } else {
                            pageHost(target)?.let { session.permissions.trustCertificate(it) }
                            session.webView?.clearSslPreferences()
                            load(target)
                        }
                    },
                )
            }
            Notices(viewModel, Modifier.align(Alignment.BottomCenter))
        }
    }

    BrowserPromptDialogs(session, requests)
    hitMenu?.let { menu ->
        HitMenu(
            menu = menu,
            onOpen = { context.openInBrowser(it) },
            onShare = { shareUrl(context, it, "") },
            onSaveImage = {
                val image = menu.image
                val view = session.webView
                if (image != null && view != null) {
                    requests.forSession(session).download(
                        view,
                        BrowserDownload(
                            url = image,
                            userAgent = view.settings.userAgentString,
                            contentDisposition = null,
                            mimeType = null,
                            referer = downloadReferrer(view.url, image),
                        ),
                    )
                }
            },
            onDismiss = { hitMenu = null },
        )
    }
}

/** The bars' glyphs stand out from the page; a fullscreen app has none, even after a video gave them back. */
@Composable
private fun SystemBars(ground: Color, hidden: Boolean, videoFullscreen: Boolean) {
    val activity = LocalContext.current as ComponentActivity
    val light = ground.luminance() > 0.5f
    LaunchedEffect(light, hidden, videoFullscreen) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = light
        bars.isAppearanceLightNavigationBars = light
        if (hidden && !videoFullscreen) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun OutsideBar(host: String, onReturn: () -> Unit, onOpenInBrowser: (() -> Unit)?) {
    val zen = LocalZenColors.current
    Row(
        Modifier.fillMaxWidth().background(zen.background).height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onReturn) {
            Icon(Icons.Outlined.Close, stringResource(R.string.web_app_return), tint = zen.ink)
        }
        Text(
            host,
            style = MaterialTheme.typography.titleMedium,
            color = zen.ink,
            maxLines = 1,
            // The end of a host is what names the site.
            overflow = TextOverflow.StartEllipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        if (onOpenInBrowser != null) {
            IconButton(onClick = onOpenInBrowser) {
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.web_app_open_in_browser), tint = zen.ink)
            }
        }
    }
}

/** A blocked popup or redirect, a link for another app, or one nobody can open. */
@Composable
private fun Notices(viewModel: MiniBrowserViewModel, modifier: Modifier) {
    val state by viewModel.state.collectAsState()
    // Kept while they animate out.
    var notice by remember { mutableStateOf(state.notice) }
    var action by remember { mutableStateOf(state.actionNotice) }
    LaunchedEffect(state.notice) { state.notice?.let { notice = it } }
    LaunchedEffect(state.actionNotice) { state.actionNotice?.let { action = it } }
    Column(modifier.padding(12.dp).widthIn(max = 420.dp)) {
        AnimatedVisibility(state.notice != null, enter = fadeIn(), exit = fadeOut()) { NoticeBanner(notice) }
        AnimatedVisibility(state.actionNotice != null, enter = fadeIn(), exit = fadeOut()) {
            BrowserActionNoticeBanner(
                notice = action,
                onAction = { viewModel.runActionNotice(action) },
                onDismiss = viewModel::dismissActionNotice,
            )
        }
    }
}

@Composable
private fun HitMenu(
    menu: BrowserHitMenu,
    onOpen: (String) -> Unit,
    onShare: (String) -> Unit,
    onSaveImage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    fun act(action: () -> Unit): () -> Unit = {
        onDismiss()
        action()
    }
    val openImage = act { menu.image?.let(onOpen) }
    val copyImage = act { menu.image?.let { copyLink(context, it) } }
    val link = menu.link
    if (link == null) {
        ImageMenu(
            menu = menu,
            onSaveImage = act(onSaveImage),
            onOpenImageInNewPage = openImage,
            onCopyImage = copyImage,
            onDismiss = onDismiss,
        )
        return
    }
    LinkMenu(
        menu = menu,
        canOpenInApp = false,
        onOpenInApp = {},
        openLabelRes = R.string.web_app_open_in_browser,
        onOpenInNewPage = act { onOpen(link) },
        onCopy = act { copyLink(context, link) },
        onShare = act { onShare(link) },
        onSaveImage = act(onSaveImage),
        onOpenImageInNewPage = openImage,
        onCopyImage = copyImage,
        onDismiss = onDismiss,
    )
}

/** Back to the app's last page in the history, or to its start page. */
private fun WebView.returnToApp(app: WebApp) {
    val history = copyBackForwardList()
    val last = (history.currentIndex - 1 downTo 0).firstOrNull { inScope(app.scope, history.getItemAtIndex(it).url) }
    if (last != null) {
        goBackOrForward(last - history.currentIndex)
    } else {
        AppLoadClock.mark(this)
        loadUrl(app.startUrl)
    }
}

private fun Context.openInBrowser(url: String) {
    startActivity(
        Intent(Intent.ACTION_VIEW, Uri.parse(url), this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}
