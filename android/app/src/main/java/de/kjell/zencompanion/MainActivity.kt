package de.kjell.zencompanion

import de.kjell.zencompanion.data.SearchEssentialsStore
import android.app.PictureInPictureParams
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import de.kjell.zencompanion.ui.browser.PrivateTabLock
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Velocity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import de.kjell.zencompanion.review.PlayInAppReview
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.AppViewModel
import de.kjell.zencompanion.ui.browser.AppOffer
import de.kjell.zencompanion.ui.browser.BrowserDefaults
import de.kjell.zencompanion.ui.browser.BrowserPages
import de.kjell.zencompanion.ui.browser.BackgroundPlayback
import de.kjell.zencompanion.ui.browser.PeekOrigin
import de.kjell.zencompanion.ui.browser.PictureInPicture
import de.kjell.zencompanion.ui.browser.ScrollHandover
import de.kjell.zencompanion.ui.browser.SpacePeekOverlay
import de.kjell.zencompanion.ui.browser.SpacePeekScrim
import de.kjell.zencompanion.ui.bookmarks.BookmarkDestinationNames
import de.kjell.zencompanion.ui.components.BookmarkSourceIcon
import de.kjell.zencompanion.ui.components.DefaultBrowser
import de.kjell.zencompanion.ui.components.nonBrowserApp
import de.kjell.zencompanion.ui.components.nonBrowserAppLabel
import de.kjell.zencompanion.ui.components.openURLExternally
import de.kjell.zencompanion.ui.components.openURLInApp
import de.kjell.zencompanion.ui.screens.DrawerMotion
import de.kjell.zencompanion.ui.screens.BookmarksPage
import de.kjell.zencompanion.ui.screens.BrowserLinkAction
import de.kjell.zencompanion.ui.screens.DrawerBackHandle
import de.kjell.zencompanion.ui.screens.DrawerReturnStrip
import de.kjell.zencompanion.ui.screens.LocalSpacesDrawer
import de.kjell.zencompanion.ui.screens.MiniBrowserScreen
import de.kjell.zencompanion.ui.screens.MozillaSignInScreen
import de.kjell.zencompanion.ui.screens.SpacesBrowserScreen
import de.kjell.zencompanion.ui.screens.SpacesDrawerState
import de.kjell.zencompanion.ui.screens.drawerBackLayer
import de.kjell.zencompanion.ui.screens.drawerCard
import de.kjell.zencompanion.ui.screens.incomingWebLink
import de.kjell.zencompanion.ui.screens.rememberDisplayCornerRadius
import de.kjell.zencompanion.ui.screens.rememberSpacesDrawerState
import de.kjell.zencompanion.ui.screens.webLinkAction
import de.kjell.zencompanion.ui.sheets.SettingsSheet
import de.kjell.zencompanion.ui.sheets.SignInHelpSheet
import de.kjell.zencompanion.ui.sheets.SyncedActivityContent
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserControlsMode
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.LaunchDestination
import de.kjell.zencompanion.data.reachable
import de.kjell.zencompanion.data.OnboardingOpening
import de.kjell.zencompanion.data.OnboardingStore
import de.kjell.zencompanion.data.WhatsNewStore
import de.kjell.zencompanion.ui.onboarding.OnboardingChoicesSaver
import de.kjell.zencompanion.ui.onboarding.OnboardingFlow
import de.kjell.zencompanion.ui.screens.Legal
import de.kjell.zencompanion.ui.sendtab.SendTabHintBanner
import de.kjell.zencompanion.ui.sendtab.SendTabHints
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.flow.first
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.ui.sheets.WhatsNewSheet
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.ZenTheme
import de.kjell.zencompanion.ui.theme.ZenLayout
import de.kjell.zencompanion.widget.WidgetLink
import de.kjell.zencompanion.widget.WidgetPublisher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Web links other apps handed over that have not opened yet. */
private const val PENDING_LINKS_KEY = "pendingIncomingLinks"

/**
 * Entry point: the spaces browser, signed in or not (port of `HomeView`).
 */
/**
 * A `FragmentActivity`, not a plain `ComponentActivity`: the system's
 * biometric prompt for locked private tabs lives on a fragment.
 */
class MainActivity : FragmentActivity() {
    /** One instance for the activity's lifetime, shared with the composition. */
    private lateinit var appViewModel: AppViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        StoreScreenshots.prepare(applicationContext, intent)
        PrivateTabLock.load(applicationContext)
        appViewModel = ViewModelProvider(this, AppViewModel.Factory(applicationContext))
            .get(AppViewModel::class.java)
        enableEdgeToEdge()
        // A recreation keeps the pending link in the ViewModel instead of
        // opening the launch intent a second time. After the process ended the
        // ViewModel is gone and the saved state carries the link that was
        // still waiting to open; one that was opened was never saved.
        if (savedInstanceState == null) {
            openIncomingLink(intent)
        } else {
            savedInstanceState.getStringArrayList(PENDING_LINKS_KEY)?.forEach(appViewModel::openLinkFromAnotherApp)
        }
        setContent {
            ZenTheme {
                if (BuildConfig.DEBUG && StoreScreenshots.scene?.isPlainPage == true) {
                    StoreScreenshots.PlainPage()
                    return@ZenTheme
                }
                val viewModel = appViewModel
                LaunchedEffect(Unit) { viewModel.bootstrap() }
                if (BuildConfig.DEBUG) LaunchedEffect(Unit) { StoreScreenshots.run(applicationContext, viewModel) }

                SpacesBrowserRoot(viewModel = viewModel)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Only a link that has not opened yet is kept; consuming it clears the
        // value, so a restart never reopens the page.
        outState.putStringArrayList(PENDING_LINKS_KEY, ArrayList(appViewModel.waitingIncomingLinks))
    }

    /**
     * A link from another app while this one is already running. `singleTask`
     * delivers it here instead of building a second copy inside the caller.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openIncomingLink(intent)
    }

    /**
     * Only `VIEW` intents with an `http`/`https`, `tara` or `zsync` data URI
     * carry a web link; `tara://widget/…` is a widget's tap.
     */
    private fun openIncomingLink(intent: Intent?) {
        // Reopening the app from Recents can replay the launch intent that
        // brought it there, with no saved instance state, so the old link
        // would open again as a new page. The system marks such a replay; a
        // link the reader just picked never carries this flag.
        val launchedFromHistory = intent != null &&
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (launchedFromHistory) return
        // A tap on one of the home-screen widgets.
        if (intent?.action == Intent.ACTION_VIEW) {
            WidgetLink.parse(intent.dataString)?.let {
                appViewModel.openWidgetLink(it)
                return
            }
        }
        val address = incomingWebLink(intent?.action, intent?.scheme, intent?.dataString) ?: return
        appViewModel.openLinkFromAnotherApp(address)
    }

    /**
     * A fullscreen web video goes Picture in Picture when the reader leaves the
     * app, and nothing else does. The video already sits on the window above
     * Compose, so the PiP window shows it as it is.
     */
    override fun onResume() {
        super.onResume()
        PrivateTabLock.setInFront(true)
        // A playback service the system refused to start in the background
        // gets its second chance now that the app is in front.
        BackgroundPlayback.appResumed()
    }

    /**
     * Leaving the screen, even for Recents, locks the private tabs again; a
     * rotation does not, nor does the system's own unlock prompt.
     */
    override fun onPause() {
        super.onPause()
        PrivateTabLock.setInFront(false)
        if (!isChangingConfigurations) PrivateTabLock.lock()
    }

    /**
     * Recents, or another app over this one in split screen: the app stays
     * resumed there, so this is where it leaves the front.
     */
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        PrivateTabLock.setInFront(isTopResumedActivity)
        if (!isTopResumedActivity && !isChangingConfigurations) PrivateTabLock.lock()
    }

    /** Gone from the screen; a prompt's own PIN screen is not leaving. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) PrivateTabLock.lock()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // The person left (Home, Recents): locked even if a prompt was up.
        // Up to Android 10 the prompt's PIN screen is an activity of its own,
        // and opening it gives this same hint: that is no leaving. Its prompt
        // is for a page that is locked already, so nothing stays open.
        val pinScreenOpening = PrivateTabLock.state.value.authenticating &&
            Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q
        if (!pinScreenOpening) PrivateTabLock.lock(left = true)
        // Android 12 and later enter on their own, from the params below.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
        if (!PictureInPicture.fullscreenVideoActive || isInPictureInPictureMode) return
        runCatching { enterPictureInPictureMode(pictureInPictureParams(active = true)) }
    }

    /** Tells the system, as a fullscreen video starts and ends, when leaving may enter PiP. */
    internal fun setPictureInPictureReady(ready: Boolean) {
        runCatching { setPictureInPictureParams(pictureInPictureParams(ready)) }
    }

    private fun pictureInPictureParams(active: Boolean): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(active)
        return builder.build()
    }
}

@Composable
private fun SpacesBrowserRoot(viewModel: AppViewModel) {
    val browser by viewModel.browser.collectAsState()
    // Read once, before the first frame needs the search layer's essentials.
    SearchEssentialsStore.load(LocalContext.current)
    val searchEssentials by SearchEssentialsStore.state.collectAsState()
    val session by viewModel.session.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    val activityState by viewModel.activity.collectAsState()
    val signedIn = session != null
    // One bookmarks page per source that is on and usable, Custom first.
    val bookmarkSources = remember(preferences.bookmarksCustomEnabled, preferences.bookmarksZenEnabled, session) {
        BookmarksSource.effectiveSources(
            customEnabled = preferences.bookmarksCustomEnabled,
            zenEnabled = preferences.bookmarksZenEnabled,
            isSignedIn = session != null,
            isDemo = session?.isDemo == true,
        )
    }

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showSignIn by remember { mutableStateOf(false) }
    var showSignInHelp by remember { mutableStateOf(false) }
    // The bookmarks page on its own, for when there is no pager to hold it
    // (signed out, or an account without spaces).
    var showBookmarksSheet by remember { mutableStateOf(false) }
    // The source the standalone bookmarks sheet shows. With two sources on it
    // starts on the one opened last; its chips switch between them.
    var sheetSourceChoice by rememberSaveable { mutableStateOf<String?>(null) }
    val sessionNotice by viewModel.sessionNotice.collectAsState()
    val context = LocalContext.current
    val onboardingStore = remember { OnboardingStore(context.applicationContext) }
    // What the onboarding opens on while it is due at this launch. A debug
    // build shows it again when started with `--ez showOnboarding true`, or
    // `showOnboardingUpdate` for the page an earlier reader gets.
    val pendingOnboarding = remember {
        val extras = (context as? Activity)?.intent?.takeIf { BuildConfig.DEBUG }
        when {
            extras?.getBooleanExtra("showOnboarding", false) == true -> OnboardingOpening.WELCOME
            extras?.getBooleanExtra("showOnboardingUpdate", false) == true -> OnboardingOpening.UPDATE
            else -> onboardingStore.pending()
        }.also { if (it != null) viewModel.noteOnboardingShown() }
    }
    // Up from the first frame, so the home screen never flashes before it.
    var showOnboarding by rememberSaveable { mutableStateOf(pendingOnboarding != null) }
    var onboardingOpening by rememberSaveable { mutableStateOf(pendingOnboarding ?: OnboardingOpening.WELCOME) }
    // The saved settings it started from: it writes back only what changed.
    var onboardingStart by rememberSaveable(stateSaver = OnboardingChoicesSaver) {
        mutableStateOf(viewModel.onboardingChoices(ContentBlocking.settings.value))
    }
    // The Settings row shows the same screens again: it must not count as the
    // first run, so finishing it leaves the "seen" flag untouched.
    var onboardingFromSettings by rememberSaveable { mutableStateOf(false) }
    // The release notes, once, at a plain start of the app. After a moment, so
    // the first frame has settled and the launch went where it goes. A debug
    // build shows them again when started with `--ez showWhatsNew true`.
    val keyboardScope = rememberCoroutineScope()
    var showWhatsNew by rememberSaveable { mutableStateOf(false) }
    val whatsNewStore = remember { WhatsNewStore(context.applicationContext, BuildConfig.VERSION_NAME) }
    val whatsNewLifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(Unit) {
        delay(600)
        // Not while the reader is away: the notes count as shown from here on.
        whatsNewLifecycle.withResumed {
            val forced = BuildConfig.DEBUG &&
                (context as? Activity)?.intent?.getBooleanExtra("showWhatsNew", false) == true
            val covered = showOnboarding || showSettings || showSignIn || showBookmarksSheet
            if (covered || session?.isDemo == true || !viewModel.mayShowWhatsNew) return@withResumed
            if (!forced && !whatsNewStore.shouldPresent()) return@withResumed
            whatsNewStore.markPresented()
            viewModel.noteWhatsNewShown()
            showWhatsNew = true
        }
    }
    val pages = remember { BrowserPages.shared(context, viewModel.browserRepository) }
    // The Settings zoom and desktop default for every page opened from now on.
    // Keyed, so they are written only when they change, and in a LaunchedEffect
    // rather than in composition. BrowserPages seeds each new page with the
    // defaults before the Search page of a launch is created, so that page
    // already has them; the effect only follows a later change. Neither reaches
    // a page already open: a page keeps its own zoom and desktop choice for its
    // lifetime.
    val defaultPageZoom = BrowserDefaults.pageZoom(preferences.pageZoom)
    LaunchedEffect(preferences.requestDesktopSite, defaultPageZoom) {
        pages.updateDisplayDefaults(
            desktopSite = preferences.requestDesktopSite,
            pageZoom = defaultPageZoom,
        )
    }
    /** The short line after tabs arrived from another device. */
    var sendHint by remember { mutableStateOf<de.kjell.zencompanion.ui.sendtab.SendTabHint?>(null) }
    // The open pages, observed rather than read off the flow: the cold start
    // asks whether any are open, and a page that arrives later must not be
    // able to change where the app launches.
    val openPages by pages.store.pages.collectAsState()
    val incomingLink by viewModel.incomingLink.collectAsState()
    // "Open app to" is where the app already is on the first frame, instead of
    // coming in after the start: the spaces open, or the page is showing. A
    // link from another app is the page this launch is for, so it keeps the
    // usual way in. A launch into the onboarding opens nothing until it is
    // done, so no keyboard comes up over it.
    val launchedIntoOnboarding = remember { showOnboarding }
    val launchDeferred = incomingLink != null || showSettings || launchedIntoOnboarding
    val launchDestination = remember { preferences.launchDestination }
    // A new tab with the field focused.
    val launchIntoSearch = !launchDeferred &&
        launchDestination == LaunchDestination.SEARCH
    // The page on screen when the app last left, when one stayed.
    val launchIntoLastPage = !launchDeferred &&
        launchDestination == LaunchDestination.LAST_TAB &&
        pages.store.lastUsedPage() != null
    val launchIntoSpaces = signedIn && launchDestination == LaunchDestination.SPACES
    // The browser is the app's screen; the spaces lie behind it on the right.
    // With no page open the app starts on the spaces, otherwise on the
    // overview of the open pages.
    val drawer = rememberSpacesDrawerState(
        initiallyOpen = !launchIntoSearch && !launchIntoLastPage &&
            (openPages.isEmpty() || launchIntoSpaces),
    )

    // A preview from the spaces or from a long-pressed link: whether its card
    // and scrim have come in, and a bump that asks for their close animation
    // (a tap on the scrim or Back).
    val peek = pages.peek
    // A space's preview dims the spaces; a link's dims the browser under it.
    val peekFromSpace = pages.peekOrigin !is PeekOrigin.Link
    var peekShown by remember { mutableStateOf(false) }
    var peekCloseRequest by remember { mutableIntStateOf(0) }
    // A link's card grown over the screen, fading off the page that now
    // shows its link.
    var peekCoverFading by remember { mutableStateOf(false) }
    val peekScope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(peek) {
        if (peek == null) {
            peekShown = false
            peekCoverFading = false
            peekCloseRequest = 0
        }
    }

    // The browser's pin path follows the account, including a sign-out that
    // happened while a page stayed open.
    SideEffect { pages.setSignedIn(signedIn) }

    // Android 12 and later: a fullscreen video over the page makes leaving the
    // app enter Picture in Picture. On older versions `onUserLeaveHint` asks.
    val pictureInPictureReady = PictureInPicture.fullscreenVideoActive
    LaunchedEffect(pictureInPictureReady) {
        (context as? MainActivity)?.setPictureInPictureReady(pictureInPictureReady)
    }

    LaunchedEffect(Unit) {
        viewModel.reviewRequests.collect {
            (context as? Activity)?.let { PlayInAppReview.request(it) }
        }
    }

    val spaces = browser.snapshot.spaces
    val currentSpace = spaces.getOrNull(browser.selectedIndex) ?: spaces.firstOrNull() ?: ZenSpaces.ZenSpace(
        id = "",
        name = "",
        icon = null,
        containerGuid = null,
        theme = null,
        pinned = emptyList(),
    )

    /** Opens a page in the one browser and closes the drawer over it. */
    fun openPage(url: String?, title: String?, openedFromSpace: Boolean, appOffer: AppOffer? = null) {
        pages.updateSpaces(spaces, currentSpace.id)
        pages.open(url, title, openedFromSpace, appOffer = appOffer)
        // A sheet would cover the page; close it like tapping a link does. The
        // bookmarks sheet goes too: an incoming VIEW intent or a received tab
        // opens behind it otherwise.
        showSettings = false
        showBookmarksSheet = false
        drawer.showRequestedPage()
    }

    fun openBrowser(
        url: String?,
        title: String?,
        openedFromSpace: Boolean = false,
        fromAnotherApp: Boolean = false,
        /** A saved link (a tab or bookmark) the reader chose: its app may take it. */
        savedLink: Boolean = openedFromSpace,
    ) {
        // "Open space links in default browser" is about the spaces drawer: only
        // a tab opened there leaves. A link another app handed over opens here
        // instead, since sending it out again would hand it straight back once
        // Tara Browser is the default browser, and so does a tab sent from another
        // device. While Tara Browser holds the browser role the option has no effect
        // (the system would only return the link to Tara Browser), so it is ignored
        // then; the Settings row stays as it is and applies again once it doesn't.
        if (
            openedFromSpace &&
            !fromAnotherApp &&
            url != null &&
            preferences.openSpaceLinksExternally &&
            !DefaultBrowser.isDefault(context)
        ) {
            openURLExternally(context, url)
            return
        }
        // A bookmark or tab whose site has an app, a Google Docs link say, is
        // handled as a tapped link is: the app takes it at once, or the page
        // opens here with the app offered when the reader asks first.
        var appOffer: AppOffer? = null
        if (url != null && savedLink && !fromAnotherApp) {
            val uri = Uri.parse(url)
            when (
                webLinkAction(
                    fromUrl = null,
                    toUrl = url,
                    hasGesture = true,
                    isMainFrame = true,
                    askBeforeApps = BrowserSettings.askBeforeOpeningApps(context),
                    hasApp = { nonBrowserApp(context, uri) != null },
                )
            ) {
                BrowserLinkAction.OPEN_NOW -> if (openURLInApp(context, uri)) return
                BrowserLinkAction.ASK -> appOffer = AppOffer(nonBrowserAppLabel(context, uri), uri)
                else -> Unit
            }
        }
        if (url != null && openedFromSpace && preferences.peekSpaceTabs) {
            // "Preview tabs from spaces": the tab floats over the spaces
            // instead of opening, until the reader opens or closes it.
            pages.updateSpaces(spaces, currentSpace.id)
            pages.startPeek(url, title)
            appOffer?.let { offer ->
                pages.peek?.viewModel?.onExternalAppRequested(offer.label) {
                    if (!openURLInApp(context, offer.url)) pages.peek?.viewModel?.onLinkUnavailable()
                }
            }
        } else {
            // A preview left behind another way (a link from another app, a
            // sent tab) goes too: the browser is what is wanted.
            pages.endPeek()
            openPage(url, title, openedFromSpace, appOffer)
        }
    }

    // Showing the spaces leaves the browser, as going home did: the pages that
    // stay are saved and put to sleep, the others go. A space's preview belongs
    // to the spaces: with them gone, its card closes.
    LaunchedEffect(drawer.isOpen) {
        if (drawer.isOpen) {
            if (pages.active != null) pages.leaveBrowser()
        } else if (pages.peek != null && pages.peekOrigin !is PeekOrigin.Link) {
            peekCloseRequest += 1
        }
    }

    // A new observer replays ON_START, so this also covers launch. Returning
    // to the foreground (e.g. after sharing from another app) refreshes what's
    // on screen, like iOS. Stops for a configuration change (dark mode, window
    // resize) are not a trip away.
    val lifecycleOwner = LocalLifecycleOwner.current
    val onboardingUp = rememberUpdatedState(showOnboarding)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    viewModel.reload()
                    viewModel.appCameToForeground()
                    pages.closeExpired()
                }
                // Start and every return to the foreground: collect tabs other
                // devices sent while the app was away (or just now).
                // Not while the onboarding is up: they would wait in memory only.
                Lifecycle.Event.ON_RESUME -> if (!onboardingUp.value) viewModel.receiveSentTabs()
                Lifecycle.Event.ON_STOP ->
                    if ((context as? Activity)?.isChangingConfigurations != true) {
                        pages.appWentToBackground()
                        // The browser is never left now: a pin still waiting to
                        // save goes through even if the process ends here.
                        pages.saveStayingPages()
                        // The system may end the app while it is away. A
                        // sign-in a page made after it finished loading (a
                        // cookie set by script) would otherwise wait for the
                        // web view's own write and could be lost.
                        android.webkit.CookieManager.getInstance().flush()
                    }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val launchPending by viewModel.launchPending.collectAsState()
    // The launch waits behind the first onboarding and then opens what was just
    // chosen there. Shown again from Settings, the onboarding opens nothing.
    var launchesAfterOnboarding by rememberSaveable { mutableStateOf(showOnboarding) }
    LaunchedEffect(launchPending, showOnboarding) {
        if (showOnboarding) return@LaunchedEffect
        val destination = if (launchesAfterOnboarding) {
            viewModel.preferences.value.launchDestination.reachable(signedIn)
        } else {
            launchPending ?: return@LaunchedEffect
        }
        launchesAfterOnboarding = false
        // Leave the settings or activity sheet where the user left it. A link
        // from another app is the tab this launch is for.
        if (incomingLink == null && !showSettings) {
            when (destination) {
                // A new tab with the address field focused and the keyboard
                // up: the browser opened it on its first frame. Only when it
                // could not (the onboarding was up) it opens here.
                LaunchDestination.SEARCH -> if (pages.active == null) openBrowser(null, null)
                // The tab switcher is where the browser starts already. Only
                // saved spaces, changed in the onboarding, are open over it.
                LaunchDestination.TABS -> if (openPages.isNotEmpty() && drawer.isOpen) drawer.close()
                // The page on screen when the app last left; the tab switcher
                // when nothing stayed. The browser opened onto it already.
                LaunchDestination.LAST_TAB -> {
                    val last = pages.store.lastUsedPage()
                    if (last != null && pages.active?.id != last.id) {
                        pages.activate(last.id)
                        drawer.showRequestedPage()
                    }
                }
                // Already open from the first frame: nothing to do and no glide.
                LaunchDestination.SPACES -> drawer.open()
            }
        }
        viewModel.consumeLaunchDestination()
    }

    // A web link from another app: the reader chose Tara Browser for it, so it opens
    // on top of the spaces screen — signed out included. Consumed first, so
    // recomposition cannot open it twice.
    LaunchedEffect(incomingLink, showOnboarding) {
        val url = incomingLink ?: return@LaunchedEffect
        if (showOnboarding) return@LaunchedEffect
        viewModel.consumeIncomingLink()
        // A sheet would cover the page; openPage closes it too.
        showSettings = false
        showWhatsNew = false
        openBrowser(url, null, fromAnotherApp = true)
    }

    // A tap on a home-screen widget, acted on once the spaces screen is up.
    // Each lands where the same action in the app leads (iOS `takeWidgetLink`).
    var overviewRequests by remember { mutableIntStateOf(0) }
    val widgetLink by viewModel.widgetLink.collectAsState()
    LaunchedEffect(widgetLink, showOnboarding) {
        val link = widgetLink ?: return@LaunchedEffect
        if (showOnboarding) return@LaunchedEffect
        viewModel.consumeWidgetLink()
        // A launch destination still waiting would undo where the widget leads.
        viewModel.consumeLaunchDestination()
        showSettings = false
        showWhatsNew = false
        when (link) {
            // A new tab with the field focused and the keyboard up.
            WidgetLink.Search -> {
                showBookmarksSheet = false
                openBrowser(null, null)
            }
            WidgetLink.Tabs -> {
                pages.endPeek()
                showBookmarksSheet = false
                drawer.close()
                overviewRequests += 1
            }
            // The space looked at last, never the bookmarks page.
            WidgetLink.Spaces -> {
                showBookmarksSheet = false
                if (browser.bookmarksPage != null) viewModel.hideBookmarks()
                drawer.open()
            }
            WidgetLink.Bookmarks -> {
                if (signedIn && spaces.isNotEmpty()) {
                    showBookmarksSheet = false
                    viewModel.showBookmarks(0)
                    drawer.open()
                } else if (bookmarkSources.isNotEmpty()) {
                    if (bookmarkSources.none { it.storageValue == sheetSourceChoice }) {
                        sheetSourceChoice = bookmarkSources.first().storageValue
                    }
                    showBookmarksSheet = true
                }
            }
            // The search essentials live in Settings.
            WidgetLink.Essentials -> {
                showBookmarksSheet = false
                showSettings = true
            }
            is WidgetLink.Space -> {
                showBookmarksSheet = false
                val index = spaces.indexOfFirst { it.id == link.id }
                if (index >= 0) viewModel.selectSpace(index)
                drawer.open()
            }
            // Handed over as a link from another app before it gets here.
            is WidgetLink.Open -> Unit
        }
    }

    // What the widgets show: the search essentials as the search shows them,
    // and the spaces. Written after a short pause, so a burst of changes is
    // drawn once.
    val widgetEssentials = searchEssentials.tiles(browser.snapshot, signedIn)
    LaunchedEffect(widgetEssentials, signedIn, spaces) {
        delay(400)
        WidgetPublisher.update(context, widgetEssentials, signedIn, spaces)
    }

    // The archive in the history sheet belongs to the account, but the sheet
    // belongs to the browser: its content is handed over here, built from the
    // account's state, so the browser never owns the data.
    val zenArchive: (@Composable (onOpenUrl: (String) -> Unit) -> Unit)? = if (signedIn) {
        { onOpenUrl ->
            SyncedActivityContent(
                state = activityState,
                onLoad = { viewModel.loadActivity() },
                onOpenUrl = { url, _ -> onOpenUrl(url) },
            )
        }
    } else {
        null
    }

    // Tabs another device sent: every one becomes an open page, the newest
    // last and therefore on screen. The browser is the app's screen now, so
    // the newest opens in it and the spaces get out of the way.
    LaunchedEffect(showOnboarding) {
        // They wait in their channel while the onboarding is up.
        if (showOnboarding) return@LaunchedEffect
        // The poll skipped while it was up.
        viewModel.receiveSentTabs()
        viewModel.receivedTabs.collect { batch ->
            // Polled for the account that has since signed out: never open it.
            if (viewModel.isStaleReceivedTabs(batch.generation)) return@collect
            val tabs = batch.tabs
            // A preview up over the spaces goes: the pages that arrived are
            // what the reader is here for. The newest arrives through the
            // browser, which puts it on top; the earlier ones wait beside it.
            pages.endPeek()
            tabs.dropLast(1).forEach { tab -> pages.open(tab.url, tab.title) }
            sendHint = SendTabHints.forTabs(tabs)
            tabs.lastOrNull()?.let { newest ->
                showSettings = false
                openBrowser(newest.url, newest.title)
            }
        }
    }

    LaunchedEffect(sendHint) {
        if (sendHint == null) return@LaunchedEffect
        delay(3_000)
        sendHint = null
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val widthPx = constraints.maxWidth.toFloat()
        val fullScreenSpaces = preferences.spacesFullScreen
        val travelPx = with(density) {
            DrawerMotion.travel(widthPx, DrawerMotion.MaxTravel.toPx(), fullScreen = fullScreenSpaces)
        }
        val travelDp = with(density) { travelPx.toDp() }
        val widthDp = with(density) { widthPx.toDp() }
        // Read by the drawer's layer and gesture code, never by composition.
        SideEffect { drawer.travelPx = travelPx }

        // A preview is the only thing a screen reader reaches while it is up:
        // the spaces (or the page) behind it are dimmed, not offered.
        // The same goes for the onboarding, which covers everything.
        val behindPeek = if (peek != null || showOnboarding) Modifier.clearAndSetSemantics { } else Modifier

        SpacesBrowserScreen(
            signedIn = signedIn,
            state = browser,
            essentialsColumns = preferences.essentialsColumns,
            sessionNotice = sessionNotice,
            onSignIn = { showSignIn = true },
            onOpenSignInHelp = { showSignInHelp = true },
            onEnterDemo = { viewModel.enterDemo() },
            onSelectSpace = { viewModel.selectSpace(it) },
            bookmarkSources = bookmarkSources,
            onShowBookmarks = { page ->
                // With a pager, the switcher animates to that page. Without
                // one (signed out, no spaces) the first source opens on its
                // own; with both sources on, the reader picks which one.
                if (signedIn && spaces.isNotEmpty()) {
                    viewModel.showBookmarks(page)
                } else if (bookmarkSources.isNotEmpty()) {
                    // Keep the last used source when it is still on.
                    if (bookmarkSources.none { it.storageValue == sheetSourceChoice }) {
                        sheetSourceChoice = bookmarkSources.first().storageValue
                    }
                    showBookmarksSheet = true
                }
            },
            onRefresh = { viewModel.refresh() },
            onDeleteTab = { id -> viewModel.deleteTab(id) },
            onRenameTab = { id, label -> viewModel.renameTab(id, label) },
            onMoveTab = { id, spaceId, folderId -> viewModel.moveTab(id, spaceId, folderId) },
            onPinTab = { id, spaceId -> viewModel.pinTab(id, spaceId) },
            onOpenBrowser = { url, title -> openBrowser(url, title, openedFromSpace = url != null) },
            onDismissSyncSetupHint = { viewModel.dismissSyncSetupHint() },
            // The browser card covers this strip while the spaces are open.
            contentStartInset = widthDp - travelDp,
            modifier = Modifier
                .drawerBackLayer(drawer)
                .then(
                    rememberDrawerClosePan(
                        drawer = drawer,
                        // The pager takes a rightward swipe unless it is on
                        // its leftmost page (bookmarks, or the first space);
                        // without one, nothing does.
                        pager = signedIn && spaces.isNotEmpty(),
                        canStart = !signedIn || spaces.isEmpty() || browser.bookmarksPage == 0 ||
                            (bookmarkSources.isEmpty() && browser.selectedIndex == 0),
                    ),
                )
                .then(behindPeek),
        )

        // In the tree from the first frame and never removed: every page opens
        // in this one browser, over the spaces.
        CompositionLocalProvider(LocalSpacesDrawer provides drawer) {
            MiniBrowserScreen(
                pages = pages,
                signedIn = signedIn,
                // A launch that lands on a page shows it from the first frame.
                startsInOverview = !(launchIntoSearch || launchIntoLastPage),
                startsOnLastPage = launchIntoLastPage,
                launchUrl = null,
                launchTitle = null,
                currentSpace = currentSpace,
                allSpaces = spaces,
                browserRepository = viewModel.browserRepository,
                forceDark = preferences.forceDark,
                forceDarkSchedule = preferences.forceDarkSchedule,
                minimalChrome = preferences.controlsMode == BrowserControlsMode.MINIMAL,
                tabLayout = preferences.tabLayout,
                linkPreviews = preferences.linkPreviews,
                sendTabProvider = viewModel.sendTabProvider,
                essentials = widgetEssentials,
                overviewRequests = overviewRequests,
                onDismiss = {},
                onOpenSettings = { showSettings = true },
                zenArchive = zenArchive,
                keptPageLifetime = preferences.keptPageLifetime,
                onSetKeptPageLifetime = { viewModel.setKeptPageLifetime(it) },
                modifier = Modifier
                    .fillMaxSize()
                    .drawerCard(drawer, rememberDisplayCornerRadius())
                    .then(behindPeek),
            )
        }

        // Over the strip of browser that stays: a tap or a drag brings it back.
        // Full screen there is no strip; the grip at the start edge is the way back.
        if (fullScreenSpaces) {
            DrawerBackHandle(
                drawer = drawer,
                modifier = Modifier.align(Alignment.CenterStart),
            )
        } else {
            DrawerReturnStrip(
                drawer = drawer,
                stripWidth = widthDp - travelDp,
                modifier = Modifier.align(Alignment.TopStart),
            )
        }

        // After the browser, so it wins over the handlers inside it while the
        // spaces are open. The gesture is the drawer's; back leaves the spaces.
        PredictiveBackHandler(enabled = drawer.isOpen && peek == null) { progress ->
            try {
                progress.collect { event ->
                    drawer.track(-event.progress * drawer.travelPx * 0.35f)
                }
                drawer.close()
            } catch (cancelled: CancellationException) {
                drawer.endTracking(0f)
                throw cancelled
            }
        }

        // Back with a preview up closes the preview first.
        BackHandler(enabled = peek != null) { peekCloseRequest += 1 }

        if (showOnboarding) {
            OnboardingFlow(
                opening = onboardingOpening,
                initial = onboardingStart,
                customEngines = preferences.customSearchEngines,
                isSignedIn = signedIn,
                onSignIn = { showSignIn = true },
                onSignInHelp = { showSignInHelp = true },
                onOpenChangelog = { openURLExternally(context, Legal.changelogURL) },
                onFinish = { choices ->
                    viewModel.saveOnboarding(choices, onboardingStart)
                    // Only a changed choice is written, like every other setting.
                    val blocking = choices.blocking(ContentBlocking.settings.value, onboardingStart)
                    if (blocking != ContentBlocking.settings.value) ContentBlocking.update(blocking)
                    if (!onboardingFromSettings) {
                        onboardingStore.markCompleted()
                        // It told what is new already.
                        whatsNewStore.markPresented()
                    }
                    onboardingFromSettings = false
                    showOnboarding = false
                },
            )
        }

        // A preview is up: the spaces or the page behind it dim, and leave the
        // screen reader's way while the card owns the screen.
        if (peek != null) {
            SpacePeekScrim(
                shown = peekShown,
                depth = if (peekFromSpace) 0.35f else 0.6f,
                onTap = { peekCloseRequest += 1 },
            )
        }

        // The top layer while a preview is up: the page and the glass controls
        // float over the spaces or over the browser. A space's card keeps clear
        // of the strip of browser that still shows while the spaces are open.
        if (peek != null) {
            SpacePeekOverlay(
                peek = peek,
                stripWidth = if (peekFromSpace) widthDp - travelDp else 0.dp,
                forceDark = preferences.forceDark,
                forceDarkSchedule = preferences.forceDarkSchedule,
                linkPreviews = preferences.linkPreviews,
                closeRequest = peekCloseRequest,
                openLabelRes = if (peekFromSpace) {
                    R.string.browser_open_as_page
                } else {
                    R.string.browser_open_here
                },
                anchor = if (peekFromSpace) null else pages.peekAnchor,
                growsOnOpen = !peekFromSpace,
                coverFading = peekCoverFading,
                placeholderColor = (pages.peekOrigin as? PeekOrigin.Link)
                    ?.session?.viewModel?.state?.value?.siteThemeColor,
                onPeekLink = { url -> pages.peekLink(url, peek) },
                onShown = { peekShown = true },
                onDismissing = { peekShown = false },
                onClose = { pages.endPeek() },
                signedIn = signedIn,
                sendTabProvider = viewModel.sendTabProvider,
                onOpenInNewPage = if (peekFromSpace) null else {
                    {
                        // The preview becomes a page of its own beside this
                        // one. The page loads the link again, so it takes the
                        // preview's spot along, as Open here does.
                        val previewView = peek.webView
                        peekScope.launch {
                            val handover = previewView?.let { ScrollHandover.anchor(it) }
                            // Another preview may have come up meanwhile: this
                            // action belongs to the one it was chosen in.
                            if (pages.peek !== peek) return@launch
                            val page = pages.openPeekAsPage(inNewTab = true) ?: return@launch
                            if (handover == null) return@launch
                            val start = android.os.SystemClock.elapsedRealtime()
                            var ready = false
                            while (android.os.SystemClock.elapsedRealtime() - start < 8000) {
                                val state = page.viewModel.state.value
                                if (state.pageError != null) return@launch
                                if (page.webView != null && !state.isLoading && state.progress > 0.7f) {
                                    ready = true
                                    break
                                }
                                delay(50)
                            }
                            // A page that never settled gets no late jump.
                            if (!ready) return@launch
                            delay(150)
                            // Only on the tab still in front, and only while
                            // the reader has not scrolled it on their own.
                            val view = page.webView ?: return@launch
                            val state = page.viewModel.state.value
                            if (pages.active?.id == page.id && view.scrollY == 0 &&
                                state.pageError == null && !state.isLoading
                            ) {
                                ScrollHandover.apply(view, handover)
                            }
                        }
                    }
                },
                onOpen = {
                    if (peekFromSpace) {
                        // The card's tab becomes an open page: the drawer gets
                        // out of the way and the browser shows the page.
                        if (pages.openPeekAsPage() != null) drawer.showRequestedPage()
                    } else {
                        // A link opens in the page it was pressed on. If that
                        // page went while the card was up, the link becomes a
                        // page of its own, and the browser follows it by itself.
                        // The card, grown over the screen, covers the page
                        // while it loads the link, and lets go once it shows,
                        // so nothing seems to reload.
                        // Where the reader is in the preview, asked before
                        // anything moves: the page opens there, not at the top.
                        val previewView = peek.webView
                        val anchor = previewView?.let { view ->
                            peekScope.async { ScrollHandover.anchor(view) }
                        }
                        val opener = pages.beginOpeningPeekInPlace()
                        if (opener == null) anchor?.cancel()
                        if (opener != null) {
                            val cover = peek
                            peekScope.launch {
                                val handover = anchor?.await()
                                // The card's growth first, then the page, for a while.
                                delay(380)
                                val start = android.os.SystemClock.elapsedRealtime()
                                while (android.os.SystemClock.elapsedRealtime() - start < 1500) {
                                    val state = opener.viewModel.state.value
                                    if (state.pageError != null || (!state.isLoading && state.progress > 0.7f)) break
                                    delay(16)
                                }
                                if (pages.peek !== cover) return@launch
                                // The page takes the preview's spot before the
                                // card lets go, so the dissolve shows no jump.
                                val view = opener.webView
                                val handOver = handover != null && view != null &&
                                    opener.viewModel.state.value.pageError == null
                                if (handOver) ScrollHandover.apply(view!!, handover!!)
                                peekCoverFading = true
                                delay(220)
                                if (pages.peek === cover) pages.endPeek()
                                if (!handOver) return@launch
                                // Once the page has finished and late content
                                // laid out, settle once more, unless the reader
                                // has scrolled on since.
                                val setY = view!!.scrollY
                                val waitStart = android.os.SystemClock.elapsedRealtime()
                                while (opener.viewModel.state.value.isLoading &&
                                    android.os.SystemClock.elapsedRealtime() - waitStart < 8000
                                ) {
                                    delay(50)
                                }
                                delay(150)
                                if (opener.webView === view && view.scrollY == setY &&
                                    opener.viewModel.state.value.pageError == null
                                ) {
                                    ScrollHandover.apply(view, handover!!)
                                }
                            }
                        }
                    }
                },
            )
        }

        // Above the browser, never in the way of a touch.
        sendHint?.let { hint ->
            SendTabHintBanner(
                hint = hint,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 16.dp, start = 20.dp, end = 20.dp)
                    .widthIn(max = ZenLayout.MaxContentWidth),
            )
        }
    }


    if (showWhatsNew) {
        // Also for a sheet that came back with the saved state.
        LaunchedEffect(Unit) { viewModel.noteWhatsNewShown() }
        WhatsNewSheet(onDismiss = { showWhatsNew = false })
        // A launch into the search: its field kept the focus, but the sheet
        // took its keyboard.
        val window = LocalWindowInfo.current
        val keyboard = LocalSoftwareKeyboardController.current
        DisposableEffect(Unit) {
            onDispose {
                if (pages.active?.viewModel?.state?.value?.isAddressFocused == true) {
                    keyboardScope.launch {
                        snapshotFlow { window.isWindowFocused }.first { it }
                        keyboard?.show()
                    }
                }
            }
        }
    }

    if (showSettings) {
        SettingsSheet(
            signedIn = signedIn,
            email = session?.email,
            isDemo = session?.isDemo == true,
            preferences = preferences,
            normalTabsCapability = browser.snapshot.normalTabsCapability,
            snapshot = browser.snapshot,
            onSignIn = {
                showSettings = false
                showSignIn = true
            },
            onSetSearchEngine = { viewModel.setSearchEngine(it) },
            onAddSearchEngine = { name, template -> viewModel.addSearchEngine(name, template) },
            onDeleteSearchEngine = { viewModel.deleteSearchEngine(it) },
            onSetOpenSpaceLinksExternally = { viewModel.setOpenSpaceLinksExternally(it) },
            onSetEssentialsColumns = { viewModel.setEssentialsColumns(it) },
            onSetSaveKind = { viewModel.setSaveKind(it) },
            onSetBookmarkSourceEnabled = { source, enabled -> viewModel.setBookmarkSourceEnabled(source, enabled) },
            onSetBookmarksZenToolbarOnly = { viewModel.setBookmarksZenToolbarOnly(it) },
            onSetLaunchDestination = { viewModel.setLaunchDestination(it) },
            onSetSpacesFullScreen = { viewModel.setSpacesFullScreen(it) },
            onSetPeekSpaceTabs = { viewModel.setPeekSpaceTabs(it) },
            onSetKeptPageLifetime = { viewModel.setKeptPageLifetime(it) },
            onSetForceDark = { viewModel.setForceDark(it) },
            onSetForceDarkSchedule = { viewModel.setForceDarkSchedule(it) },
            onSetControlsMode = { viewModel.setControlsMode(it) },
            onSetTabLayout = { viewModel.setTabLayout(it) },
            onSetPageZoom = { viewModel.setPageZoom(it) },
            onSetRequestDesktopSite = { viewModel.setRequestDesktopSite(it) },
            onSetLinkPreviews = { viewModel.setLinkPreviews(it) },
            onClearWebsiteData = { de.kjell.zencompanion.ui.browser.clearBrowserWebsiteData(context) },
            onSignOut = {
                showSettings = false
                // Clears the account's encrypted store and sync cache, and the
                // sign-in page's own web session. The mini-browser stays: its
                // pages, history, website data and site permissions are the
                // phone's, not the account's.
                viewModel.signOut()
            },
            onOpenOnboarding = {
                // The sheet goes first: the onboarding is the whole screen and
                // the reader lands back on the browser once it is done.
                showSettings = false
                onboardingStart = viewModel.onboardingChoices(ContentBlocking.settings.value)
                onboardingOpening = OnboardingOpening.WELCOME
                onboardingFromSettings = true
                showOnboarding = true
            },
            onDone = { showSettings = false },
        )
    }

    if (showSignIn) {
        // Modal sheet with #FBFBFC background matching the Mozilla sign-in page
        ZenSheet(
            onDismiss = { showSignIn = false },
            skipPartiallyExpanded = true,
            containerColor = Color(0xFFFBFBFC),
        ) {
            MozillaSignInScreen(
                onFinishLogin = { login ->
                    // Completes FxA + persists the session; failures rethrow so
                    // the sign-in sheet keeps its error bubble and stays open.
                    viewModel.completeWebLogin(login)
                    showSignIn = false
                },
                onCancel = { showSignIn = false },
            )
        }
    }

    if (showSignInHelp) {
        SignInHelpSheet(
            onOpenMozilla = {
                showSignInHelp = false
                openURLExternally(context, "https://accounts.firefox.com")
            },
            onDone = { showSignInHelp = false },
        )
    }

    val sheetSource = bookmarkSources.firstOrNull { it.storageValue == sheetSourceChoice }
        ?: bookmarkSources.firstOrNull()
    if (showBookmarksSheet && sheetSource != null) {
        ZenSheet(
            onDismiss = { showBookmarksSheet = false },
            skipPartiallyExpanded = true,
        ) {
            Column(Modifier.fillMaxSize()) {
                if (bookmarkSources.size > 1) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 24.dp, end = 24.dp, top = 8.dp),
                    ) {
                        bookmarkSources.forEach { source ->
                            FilterChip(
                                selected = source == sheetSource,
                                onClick = { sheetSourceChoice = source.storageValue },
                                label = { Text(BookmarkDestinationNames.shortTitle(source)) },
                                leadingIcon = {
                                    BookmarkSourceIcon(source = source, size = 16.dp)
                                },
                            )
                        }
                    }
                }
                // Keyed by the source: the page's holder and its coroutine
                // scope must not survive a source switch, or the old holder's
                // collectors stay alive and multiply the page's reads.
                key(sheetSource) {
                    BookmarksPage(
                        source = sheetSource,
                        showsSourceInTitle = false,
                        onOpenUrl = { url, title ->
                            showBookmarksSheet = false
                            openBrowser(url, title, savedLink = true)
                        },
                        onClose = { showBookmarksSheet = false },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** How far the finger has come toward closing the drawer, across drag events. */
private class DrawerPanTravel {
    var px = 0f
}

/**
 * A swipe to the right on the spaces brings the browser back with the finger.
 * It starts only where the spaces pager cannot scroll right (its first space)
 * or where there is none (signed out, no spaces), so paging between spaces and
 * vertical scrolling stay untouched. Once past the end, a release closes the
 * drawer when it went far enough or flicked toward the browser.
 *
 * With a pager the drag arrives as the scroll the pager could not take; without
 * one it is read off the gesture itself.
 */
@Composable
private fun rememberDrawerClosePan(
    drawer: SpacesDrawerState,
    /** A spaces pager is on screen and takes a rightward swipe. */
    pager: Boolean,
    /** The first space is in view, or there is no pager at all. */
    canStart: Boolean,
): Modifier {
    // Read when the drag arrives, not when this is built: the pager moves on.
    val canStartNow by rememberUpdatedState(canStart)
    val travel = remember { DrawerPanTravel() }
    val density = LocalDensity.current
    val overscrollClosePx = with(density) { DrawerMotion.OverscrollClose.toPx() }

    val connection = remember(drawer, overscrollClosePx) {
        /** The finger lifted past the end: close if it went far or flicked. */
        fun release(closingVelocityPx: Float) {
            val overscroll = travel.px
            travel.px = 0f
            if (
                DrawerMotion.closesFromOverscroll(
                    overscrollPx = overscroll,
                    closeDistancePx = overscrollClosePx,
                    closingVelocityPx = closingVelocityPx,
                    flickVelocityPx = drawer.flickVelocityPx,
                )
            ) {
                drawer.close()
            } else {
                drawer.endTracking(-closingVelocityPx)
            }
        }
        object : NestedScrollConnection {
            /** A drag back to the left gives the drawer its travel back first. */
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!drawer.isOpen || !drawer.isTracking || available.x >= 0f) return Offset.Zero
                val give = available.x.coerceAtLeast(-travel.px)
                if (give == 0f) return Offset.Zero
                travel.px += give
                drawer.track(-travel.px)
                return Offset(give, 0f)
            }

            /** What the pager could not take: the drawer follows the finger. */
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!drawer.isOpen || source != NestedScrollSource.UserInput) return Offset.Zero
                if (available.x <= 0f) return Offset.Zero
                // Past the first space only a drag already under way is ours.
                if (!drawer.isTracking && !canStartNow) return Offset.Zero
                travel.px += available.x
                drawer.track(-travel.px)
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!drawer.isTracking) return Velocity.Zero
                release(available.x)
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!drawer.isTracking) return Velocity.Zero
                release(available.x)
                return Velocity.Zero
            }
        }
    }

    val drag: Modifier = if (pager) {
        Modifier
    } else {
        Modifier.pointerInput(drawer, canStart) {
            if (!canStart) return@pointerInput
            val tracker = VelocityTracker()
            var dragged = 0f
            detectHorizontalDragGestures(
                onDragStart = {
                    dragged = 0f
                    tracker.resetTracking()
                },
                onDragEnd = { drawer.endTracking(-tracker.calculateVelocity().x) },
                onDragCancel = { drawer.endTracking(0f) },
            ) { change, amount ->
                change.consume()
                if (!drawer.isOpen) return@detectHorizontalDragGestures
                dragged = (dragged + amount).coerceAtLeast(0f)
                tracker.addPosition(change.uptimeMillis, change.position)
                drawer.track(-dragged)
            }
        }
    }

    return Modifier.nestedScroll(connection).then(drag)
}
