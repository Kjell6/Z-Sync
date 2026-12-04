package de.kjell.zencompanion

import android.app.PictureInPictureParams
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.motion.springStiffness
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.kjell.zencompanion.review.PlayInAppReview
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.AppViewModel
import de.kjell.zencompanion.ui.browser.BrowserPages
import de.kjell.zencompanion.ui.browser.BackgroundPlayback
import de.kjell.zencompanion.ui.browser.PeekOrigin
import de.kjell.zencompanion.ui.browser.PictureInPicture
import de.kjell.zencompanion.ui.browser.SpacePeekOverlay
import de.kjell.zencompanion.ui.browser.SpacePeekScrim
import de.kjell.zencompanion.ui.components.DefaultBrowser
import de.kjell.zencompanion.ui.components.openURLExternally
import de.kjell.zencompanion.ui.screens.MiniBrowserScreen
import de.kjell.zencompanion.ui.screens.MozillaSignInScreen
import de.kjell.zencompanion.ui.screens.SpacesBrowserScreen
import de.kjell.zencompanion.ui.screens.incomingWebLink
import de.kjell.zencompanion.ui.sheets.SettingsSheet
import de.kjell.zencompanion.ui.sheets.SignInHelpSheet
import de.kjell.zencompanion.ui.sheets.SyncedActivitySheet
import de.kjell.zencompanion.ui.sheets.WhatsNewSheet
import de.kjell.zencompanion.ui.sheets.ContentBlockingSetupScreen
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.OnboardingStore
import de.kjell.zencompanion.ui.screens.OnboardingScreen
import de.kjell.zencompanion.ui.sendtab.SendTabHintBanner
import de.kjell.zencompanion.ui.sendtab.SendTabHints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.ZenTheme
import de.kjell.zencompanion.ui.theme.ZenLayout
import java.util.UUID
import kotlinx.coroutines.delay

/** The browser comes up like a cover: it settles without a bounce. */
private val BrowserCoverIn = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = springStiffness(0.45),
    visibilityThreshold = 0.001f,
)
private val BrowserCoverOut = spring(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = springStiffness(0.35),
    visibilityThreshold = 0.001f,
)

/**
 * Lets the expensive frames of a change pass before a move starts timing
 * itself: waits for two quick frames in a row, a third of a second at most.
 */
private suspend fun awaitSettledFrames() {
    val start = withFrameNanos { it }
    var last = start
    var quick = 0
    while (true) {
        val now = withFrameNanos { it }
        quick = if (now - last < 25_000_000L) quick + 1 else 0
        last = now
        // A screen that only manages 30 Hz never has quick frames: give up in time.
        if (quick >= 2 || now - start >= 333_000_000L) return
    }
}

/** The browser being open. The pages live in [BrowserPages]; [url] reopens one after the process died. */
private data class BrowserLaunch(
    val url: String?,
    val title: String?,
    val overview: Boolean,
    /**
     * Tells two launches apart, even when they name the same address: each is
     * its own browser instead of inheriting the last one's screen.
     */
    val id: String = UUID.randomUUID().toString(),
)

/** Keeps an open browser across configuration changes (theme, font size, locale). */
private val BrowserLaunchSaver = listSaver<BrowserLaunch?, Any?>(
    save = { launch ->
        if (launch == null) emptyList() else listOf(launch.url, launch.title, launch.overview, launch.id)
    },
    restore = { values ->
        if (values.isEmpty()) null else BrowserLaunch(
            values[0] as String?,
            values[1] as String?,
            values[2] as Boolean,
            // State saved by a version without launch ids restores as a new one.
            values.getOrNull(3) as? String ?: UUID.randomUUID().toString(),
        )
    },
)

/** A web link another app handed over that has not opened yet. */
private const val PENDING_LINK_KEY = "pendingIncomingLink"

/**
 * Entry point: the spaces browser, signed in or not (port of `HomeView`).
 */
class MainActivity : ComponentActivity() {
    /** One instance for the activity's lifetime, shared with the composition. */
    private lateinit var appViewModel: AppViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            savedInstanceState.getString(PENDING_LINK_KEY)?.let(appViewModel::openLinkFromAnotherApp)
        }
        setContent {
            ZenTheme {
                val viewModel = appViewModel
                LaunchedEffect(Unit) { viewModel.bootstrap() }

                SpacesBrowserRoot(viewModel = viewModel)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Only a link that has not opened yet is kept; consuming it clears the
        // value, so a restart never reopens the page.
        outState.putString(PENDING_LINK_KEY, appViewModel.incomingLink.value)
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

    /** Only `VIEW` intents with an `http`/`https` or `zsync` data URI carry a web link. */
    private fun openIncomingLink(intent: Intent?) {
        // Reopening the app from Recents can replay the launch intent that
        // brought it there, with no saved instance state, so the old link
        // would open again as a new page. The system marks such a replay; a
        // link the reader just picked never carries this flag.
        val launchedFromHistory = intent != null &&
            (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        if (launchedFromHistory) return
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
        // A playback service the system refused to start in the background
        // gets its second chance now that the app is in front.
        BackgroundPlayback.appResumed()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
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
    val session by viewModel.session.collectAsState()
    val preferences by viewModel.preferences.collectAsState()
    val activityState by viewModel.activity.collectAsState()
    val whatsNewVisible by viewModel.whatsNewVisible.collectAsState()
    val blockingAsked by ContentBlocking.asked.collectAsState()
    val signedIn = session != null

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showSignIn by remember { mutableStateOf(false) }
    var showSignInHelp by remember { mutableStateOf(false) }
    var activeBrowserLaunch by rememberSaveable(stateSaver = BrowserLaunchSaver) { mutableStateOf<BrowserLaunch?>(null) }
    var showActivity by rememberSaveable { mutableStateOf(false) }
    val sessionNotice by viewModel.sessionNotice.collectAsState()
    val context = LocalContext.current
    val onboardingStore = remember { OnboardingStore(context.applicationContext) }
    // Up from the first frame on a fresh install. A debug build shows it again
    // when started with `--ez showOnboarding true`.
    var showOnboarding by rememberSaveable {
        mutableStateOf(
            onboardingStore.shouldShow() ||
                (BuildConfig.DEBUG && (context as? Activity)?.intent?.getBooleanExtra("showOnboarding", false) == true),
        )
    }
    val pages = remember { BrowserPages.shared(context, viewModel.browserRepository) }
    val openPages by pages.store.pages.collectAsState()
    /** The short line after tabs arrived from another device. */
    var sendHint by remember { mutableStateOf<de.kjell.zencompanion.ui.sendtab.SendTabHint?>(null) }

    // A preview from the spaces or from a long-pressed link: whether its card
    // and scrim have come in, and a bump that asks for their close animation
    // (a tap on the scrim or Back).
    val peek = pages.peek
    // A space's preview dims the spaces; a link's dims the browser under it.
    val peekFromSpace = pages.peekOrigin !is PeekOrigin.Link
    var peekShown by remember { mutableStateOf(false) }
    var peekCloseRequest by remember { mutableIntStateOf(0) }
    LaunchedEffect(peek) {
        if (peek == null) {
            peekShown = false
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

    // Once per app version, after the first frame has had a moment to settle,
    // and only for readers who used an earlier version (see WhatsNewController).
    // Only the main activity reaches this: sharing from another app opens
    // ShareActivity, which never builds AppViewModel, so a share cannot
    // trigger the sheet. A browser opened at launch (a link from another app)
    // keeps the screen; the notes wait for the next launch.
    LaunchedEffect(Unit) {
        delay(450)
        if (activeBrowserLaunch == null) viewModel.presentWhatsNewIfNeeded()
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

    val browserWanted = activeBrowserLaunch != null && blockingAsked
    /** The browser is composed: up, or on its way in or out. */
    var browserComposed by remember { mutableStateOf(browserWanted) }
    /** How far the browser sits below the screen: 0 is up, 1 is gone. */
    val coverOffset = remember { Animatable(if (browserWanted) 0f else 1f) }
    /** The launch on screen, kept while the browser slides out after it ended. */
    val shownLaunch = remember { arrayOfNulls<BrowserLaunch>(1) }
    /** The reader left with pages open: they let go once the browser is gone. */
    var leavePending by rememberSaveable { mutableStateOf(false) }
    val reducedMotion = rememberReducedMotion()

    fun finishLeaving() {
        if (!leavePending) return
        leavePending = false
        pages.leaveBrowser(captured = true)
    }

    // A page comes up from the bottom and goes back down, all of it at once —
    // page, bar and the color under them — like the cover on iOS. From home
    // the overview fades in over the spaces on its own, dock included, so the
    // screen itself only has to be there.
    LaunchedEffect(browserWanted) {
        if (browserWanted) {
            browserComposed = true
            if (reducedMotion || shownLaunch[0]?.overview == true) {
                coverOffset.snapTo(0f)
                return@LaunchedEffect
            }
            // The first frames build the page's WebView and are slow; a move
            // started under them would be over before it was seen.
            awaitSettledFrames()
            coverOffset.animateTo(0f, BrowserCoverIn)
        } else if (browserComposed) {
            // A link's preview belongs to the browser it dims: it goes with it.
            pages.endPeek()
            if (!reducedMotion) {
                // Leaving shoots the page for the overview, which costs a frame.
                awaitSettledFrames()
                coverOffset.animateTo(1f, BrowserCoverOut)
            }
            browserComposed = false
            coverOffset.snapTo(1f)
            shownLaunch[0] = null
            finishLeaving()
        } else {
            // Recreated while the browser slid out: it is gone, its pages still have to go.
            finishLeaving()
        }
    }

    fun openBrowser(
        url: String?,
        title: String?,
        openedFromSpace: Boolean = false,
        fromAnotherApp: Boolean = false,
    ) {
        // A link another app handed over always opens here: sending it out
        // again would hand it straight back once Z-Sync is the default browser.
        // For the same reason the setting is ignored (and hidden in Settings)
        // while Z-Sync holds the browser role; it applies again once it doesn't.
        if (
            !fromAnotherApp &&
            url != null &&
            preferences.alwaysOpenExternally &&
            !DefaultBrowser.isDefault(context)
        ) {
            openURLExternally(context, url)
        } else if (url != null && openedFromSpace && preferences.peekSpaceTabs && blockingAsked) {
            // "Preview tabs from spaces": the tab floats over the spaces
            // instead of opening, until the reader opens or closes it.
            pages.updateSpaces(spaces, currentSpace.id)
            pages.startPeek(url, title)
        } else {
            // Back before the last browser has slid away: its pages go first.
            // A preview left behind another way (a link from another app, a
            // sent tab, the + button) goes too: the browser is what is wanted.
            pages.endPeek()
            finishLeaving()
            pages.updateSpaces(spaces, currentSpace.id)
            pages.open(url, title, openedFromSpace)
            activeBrowserLaunch = BrowserLaunch(url, title, overview = false)
        }
    }

    // A new observer replays ON_START, so this also covers launch. Returning
    // to the foreground (e.g. after sharing from another app) refreshes what's
    // on screen, like iOS. Stops for a configuration change (dark mode, window
    // resize) are not a trip away.
    val lifecycleOwner = LocalLifecycleOwner.current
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
                Lifecycle.Event.ON_RESUME -> viewModel.receiveSentTabs()
                Lifecycle.Event.ON_STOP ->
                    if ((context as? Activity)?.isChangingConfigurations != true) {
                        viewModel.appWentToBackground()
                        pages.appWentToBackground()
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

    val incomingLink by viewModel.incomingLink.collectAsState()
    val searchOnOpenPending by viewModel.searchOnOpenPending.collectAsState()
    LaunchedEffect(searchOnOpenPending) {
        if (!searchOnOpenPending) return@LaunchedEffect
        // Leave an open browser, settings or activity sheet where the user left
        // it. A link from another app is the tab this launch is for.
        if (incomingLink == null && activeBrowserLaunch == null && !showSettings && !showActivity) {
            openBrowser(null, null)
        }
        viewModel.consumeSearchOnOpen()
    }

    // A web link from another app: the reader chose Z-Sync for it, so it opens
    // on top of the spaces screen — signed out included. Consumed first, so
    // recomposition cannot open it twice.
    LaunchedEffect(incomingLink) {
        val url = incomingLink ?: return@LaunchedEffect
        viewModel.consumeIncomingLink()
        // A sheet would cover the page; close it like tapping a link does.
        showSettings = false
        showActivity = false
        openBrowser(url, null, fromAnotherApp = true)
    }

    // Tabs another device sent: every one becomes an open page, the newest
    // last and therefore on screen. Without a browser up, the newest opens.
    LaunchedEffect(Unit) {
        viewModel.receivedTabs.collect { batch ->
            // Polled for the account that has since signed out: never open it.
            if (viewModel.isStaleReceivedTabs(batch.generation)) return@collect
            val tabs = batch.tabs
            // Back before the pages land. A pending departure ends the browser
            // session, and doing it after the pages opened would close the
            // batch that just arrived. A preview up over the spaces goes too:
            // the pages that arrived are what the reader is here for.
            pages.endPeek()
            finishLeaving()
            tabs.forEach { tab -> pages.open(tab.url, tab.title) }
            sendHint = SendTabHints.forTabs(tabs)
            if (activeBrowserLaunch == null && tabs.isNotEmpty()) {
                showSettings = false
                showActivity = false
                val newest = tabs.last()
                activeBrowserLaunch = BrowserLaunch(newest.url, newest.title, overview = false)
            }
        }
    }

    LaunchedEffect(sendHint) {
        if (sendHint == null) return@LaunchedEffect
        delay(3_000)
        sendHint = null
    }

    Box(Modifier.fillMaxSize()) {
        // A preview is the only thing a screen reader reaches while it is up:
        // the spaces (or the page) behind it are dimmed, not offered.
        val behindPeek = if (peek != null) Modifier.clearAndSetSemantics { } else Modifier
        Box(Modifier.fillMaxSize().then(behindPeek)) {
        SpacesBrowserScreen(
            signedIn = signedIn,
            isDemo = session?.isDemo == true,
            state = browser,
            essentialsColumns = preferences.essentialsColumns,
            toolbarPlacement = preferences.toolbarPlacement,
            sessionNotice = sessionNotice,
            onSignIn = { showSignIn = true },
            onOpenSignInHelp = { showSignInHelp = true },
            onEnterDemo = { viewModel.enterDemo() },
            onSelectSpace = { viewModel.selectSpace(it) },
            onRefresh = { viewModel.refresh() },
            onDeleteTab = { id -> viewModel.deleteTab(id) },
            onRenameTab = { id, label -> viewModel.renameTab(id, label) },
            onMoveTab = { id, spaceId, folderId -> viewModel.moveTab(id, spaceId, folderId) },
            onPinTab = { id, spaceId -> viewModel.pinTab(id, spaceId) },
            onOpenAccount = { showSettings = true },
            onOpenActivity = { showActivity = true },
            onOpenBrowser = { url, title -> openBrowser(url, title, openedFromSpace = url != null) },
            pageCount = openPages.size,
            onOpenPages = {
                // The overview is the browser: a preview up over the spaces goes.
                pages.endPeek()
                finishLeaving()
                activeBrowserLaunch = BrowserLaunch(null, null, overview = true)
            },
            onDismissSyncSetupHint = { viewModel.dismissSyncSetupHint() },
        )
        }

        if (showOnboarding) {
            OnboardingScreen(
                onFinish = {
                    onboardingStore.markCompleted()
                    showOnboarding = false
                },
            )
        }

        val launch = activeBrowserLaunch
        // The first browser waits for the content-blocking answer (below), so
        // its first page already loads with the reader's choice.
        if (launch != null && blockingAsked) shownLaunch[0] = launch
        val presented = shownLaunch[0]
        if (browserComposed && presented != null) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { translationY = coverOffset.value * size.height }
                    // Under a link's preview: dimmed, and out of the screen
                    // reader's way while the card owns the screen.
                    .then(if (peek != null) Modifier.clearAndSetSemantics { } else Modifier),
            ) {
                // Keyed by launch: a link that arrives while the last browser is
                // showing (its overview or history up) starts a browser of its own
                // instead of putting the new page behind the old screen.
                key(presented.id) {
                    MiniBrowserScreen(
                        pages = pages,
                        signedIn = signedIn,
                        startsInOverview = presented.overview,
                        launchUrl = presented.url,
                        launchTitle = presented.title,
                        currentSpace = currentSpace,
                        allSpaces = spaces,
                        browserRepository = viewModel.browserRepository,
                        sendTabProvider = viewModel.sendTabProvider,
                        onDismiss = { activeBrowserLaunch = null },
                        onLeave = {
                            // Shot now, while the page still shows; the pages
                            // let go once the screen is out of sight.
                            pages.active?.let(pages::capture)
                            leavePending = true
                            activeBrowserLaunch = null
                        },
                    )
                }
                // On its way out the browser takes no touch and no back.
                if (!browserWanted) {
                    BackHandler {}
                    Box(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false).consume()
                                }
                            },
                    )
                }
            }
        }

        // Over whatever the preview came from, under the card: the gaps beside
        // the card's rounded corners are dimmed too. Inside this Box the browser
        // cover is composed first, so a link's scrim dims the browser as well.
        if (peek != null) {
            SpacePeekScrim(
                shown = peekShown,
                onTap = { peekCloseRequest += 1 },
            )
        }

        // The top layer while a preview is up: the page and the glass controls
        // float over the spaces or over the browser. Main has no drawer strip,
        // so the card keeps its 12dp margins on both sides.
        if (peek != null) {
            SpacePeekOverlay(
                peek = peek,
                stripWidth = 0.dp,
                closeRequest = peekCloseRequest,
                openLabelRes = if (peekFromSpace) {
                    R.string.browser_open_as_page
                } else {
                    R.string.browser_open_here
                },
                onPeekLink = { url -> pages.peekLink(url, peek) },
                onShown = { peekShown = true },
                onDismissing = { peekShown = false },
                onClose = { pages.endPeek() },
                onOpen = {
                    if (peekFromSpace) {
                        val url = peek.webView?.url
                            ?: peek.viewModel.state.value.currentUrl.ifEmpty { peek.startUrl }
                        val title = peek.viewModel.state.value.currentTitle
                        if (pages.openPeekAsPage() != null) {
                            activeBrowserLaunch = BrowserLaunch(url, title, overview = false)
                        }
                    } else if (pages.openPeekInPlace()) {
                        // The page the link came from was closed while the card
                        // was up, so the link became a page of its own. A
                        // browser already up follows its active page by itself.
                        if (activeBrowserLaunch == null) {
                            activeBrowserLaunch = BrowserLaunch(
                                peek.webView?.url ?: peek.viewModel.state.value.currentUrl
                                    .ifEmpty { peek.startUrl },
                                peek.viewModel.state.value.currentTitle,
                                overview = false,
                            )
                        }
                    }
                },
            )
        }

        // Above the page and the overview, never in the way of a touch.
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

    // Back with a preview up closes the preview first.
    BackHandler(enabled = peek != null) { peekCloseRequest += 1 }

    if (showActivity && signedIn) {
        SyncedActivitySheet(
            state = activityState,
            onLoad = { viewModel.loadActivity() },
            onDismiss = { showActivity = false },
            onOpenUrl = { url, title ->
                showActivity = false
                openBrowser(url, title)
            },
        )
    }

    if (showSettings) {
        // The browser's archive can change this while Settings is closed.
        LaunchedEffect(Unit) { viewModel.reloadKeptPageLifetime() }
        SettingsSheet(
            signedIn = signedIn,
            email = session?.email,
            isDemo = session?.isDemo == true,
            preferences = preferences,
            normalTabsCapability = browser.snapshot.normalTabsCapability,
            onSignIn = {
                showSettings = false
                showSignIn = true
            },
            onSetSearchEngine = { viewModel.setSearchEngine(it) },
            onAddSearchEngine = { name, template -> viewModel.addSearchEngine(name, template) },
            onDeleteSearchEngine = { viewModel.deleteSearchEngine(it) },
            onSetAlwaysOpenExternally = { viewModel.setAlwaysOpenExternally(it) },
            onSetEssentialsColumns = { viewModel.setEssentialsColumns(it) },
            onSetSaveKind = { viewModel.setSaveKind(it) },
            onSetToolbarPlacement = { viewModel.setToolbarPlacement(it) },
            onSetOpenIntoSearch = { viewModel.setOpenIntoSearch(it) },
            onSetKeepOnlyChosenPages = { viewModel.setKeepOnlyChosenPages(it) },
            onSetPeekSpaceTabs = { viewModel.setPeekSpaceTabs(it) },
            onSetKeptPageLifetime = { viewModel.setKeptPageLifetime(it) },
            onClearWebsiteData = { de.kjell.zencompanion.ui.browser.clearBrowserWebsiteData(context) },
            onSignOut = {
                showSettings = false
                // Clears the account's encrypted store and sync cache, and the
                // sign-in page's own web session. The mini-browser stays: its
                // pages, history, website data and site permissions are the
                // phone's, not the account's.
                viewModel.signOut()
            },
            onOpenWhatsNew = {
                showSettings = false
                viewModel.openWhatsNew()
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

    if (whatsNewVisible) {
        WhatsNewSheet(onDismiss = { viewModel.dismissWhatsNew() })
    }

    // Asked once, in front of the first browser the reader opens, however it
    // opens — signed in or not. Back does nothing: Continue is the answer.
    if (!blockingAsked && activeBrowserLaunch != null) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            ContentBlockingSetupScreen()
        }
    }
}
