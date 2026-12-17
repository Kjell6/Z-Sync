package de.kjell.zencompanion.ui.browser

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.outlined.AddBox
import androidx.compose.material.icons.outlined.AddToPhotos
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.IndeterminateCheckBox
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.ContentBlockingSettings
import de.kjell.zencompanion.data.ForceDarkSchedule
import de.kjell.zencompanion.data.SitePermission
import de.kjell.zencompanion.ui.components.openURLExternally
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.screens.BrowserActionNoticeBanner
import de.kjell.zencompanion.ui.screens.BrowserBookmarkSheetHost
import de.kjell.zencompanion.ui.screens.liveBookmarkStore
import de.kjell.zencompanion.ui.screens.BrowserHitMenu
import de.kjell.zencompanion.ui.screens.BrowserPageError
import de.kjell.zencompanion.ui.screens.Fullscreen
import de.kjell.zencompanion.ui.screens.ImageMenu
import de.kjell.zencompanion.ui.screens.LinkMenu
import de.kjell.zencompanion.ui.screens.MiniBrowserWebView
import de.kjell.zencompanion.ui.screens.NoticeBanner
import de.kjell.zencompanion.ui.screens.PageRequests
import de.kjell.zencompanion.ui.screens.activity
import de.kjell.zencompanion.ui.screens.copyLink
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.chrome
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuGroupGap
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.SearchEssentialsStore
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.ui.sendtab.SendToDeviceMenu
import de.kjell.zencompanion.ui.sheets.SendToDeviceSheet
import de.kjell.zencompanion.util.Haptics
import de.kjell.zencompanion.webapp.shareUrl
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenTheme
import de.kjell.zencompanion.ui.theme.liftBorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How a preview card is leaving: back to the spaces, or on into the browser. */
private enum class PeekExit { CLOSE, OPEN }

/** The card keeps to the part of the screen the spaces cover. */
private val PeekCorner = 32.dp
private val PeekGap = 14.dp
private val PeekControlRow = 44.dp
private val PeekGroupRoom = 58.dp
private val PeekInset = 12.dp
private val PeekButtonGap = 12.dp

/**
 * The dim behind a preview card, over the whole screen and under the browser
 * card, so the gaps beside the browser strip's rounded corners are dimmed too.
 * [depth] is how dark it gets: a long-pressed link's page sinks further back
 * than the spaces do, so the card reads as the one thing in front.
 */
@Composable
fun SpacePeekScrim(shown: Boolean, depth: Float = 0.35f, onTap: () -> Unit) {
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (shown) depth else 0f,
        animationSpec = tween(200),
        label = "peekScrim",
    )
    // A tap before the card has come in is swallowed, never passed to the
    // tab underneath and never taken as a close: the reader has seen nothing
    // yet, and the tap was meant for neither.
    val close by rememberUpdatedState(onTap)
    val open by rememberUpdatedState(shown)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer { this.alpha = alpha }
            .background(Color.Black)
            .clearAndSetSemantics { }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { if (open) close() })
            },
    )
}

/**
 * A tab tapped inside a space, floating over the spaces as a card instead of
 * opening in the browser (with "Preview tabs from spaces" on). From here the
 * reader either lets it go, leaving nothing behind, or opens it as a real page.
 *
 * The card sits over the spaces only, clear of the strip of browser that stays
 * on the leading edge, so the drawer still closes from there.
 */
@Composable
fun SpacePeekOverlay(
    peek: PageSession,
    /** The width of the browser strip still showing at the leading edge. */
    stripWidth: Dp,
    /** Darken the previewed page through Dark Reader, like the browser does. */
    forceDark: Boolean,
    forceDarkSchedule: ForceDarkSchedule,
    /** A long press on a link previews it; off falls back to the plain menu. */
    linkPreviews: Boolean = true,
    /** Bumped to ask for the close animation (a tap on the scrim or Back). */
    closeRequest: Int,
    /** "Open as page" for a space's tab, "Open here" for a link. */
    @androidx.annotation.StringRes openLabelRes: Int,
    /**
     * Where the finger held the link, in window pixels. The card grows out of
     * that point and shrinks back into it; null grows from the centre.
     */
    anchor: androidx.compose.ui.geometry.Offset? = null,
    /**
     * Opening grows the card over the whole screen instead of fading it: the
     * page it shows is the page the browser then shows. The caller ends the
     * preview, through [coverFading], once the browser shows that page.
     */
    growsOnOpen: Boolean = false,
    /** The grown card fades off the page that now shows its link. */
    coverFading: Boolean = false,
    /**
     * What the card shows until its page has painted: the background of the
     * page a link was pressed in. Null takes the app's own background.
     */
    placeholderColor: Color? = null,
    /** A link long-pressed inside the preview loads there. */
    onPeekLink: (String) -> Unit,
    /** The card and scrim have come in. */
    onShown: () -> Unit,
    /** The card is leaving; the scrim fades with it. */
    onDismissing: () -> Unit,
    /** Nothing stays. */
    onClose: () -> Unit,
    /** The preview became a page; the drawer closes over it. */
    onOpen: () -> Unit,
    /** Signed in: Send to Device and the custom essentials are on offer. */
    signedIn: Boolean = false,
    /** Where Send to Device sends; null offers no Send to Device. */
    sendTabProvider: SendTabProvider? = null,
    /**
     * A link's preview becomes a page of its own beside the page it was
     * pressed in. Null for a space's tab, whose main button already does.
     */
    onOpenInNewPage: (() -> Unit)? = null,
) {
    val reduceMotion = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val zen = LocalZenColors.current
    val shape = RoundedCornerShape(PeekCorner)

    // A link's card starts small at the finger and grows out of it, so the
    // press and the preview read as one movement.
    val fromLink = anchor != null
    val fade = remember { Animatable(0f) }
    val scale = remember { Animatable(if (fromLink && !reduceMotion) LinkStartScale else 0.92f) }
    // 0 as a card, 1 grown over the whole screen on its way to becoming the page.
    val grow = remember { Animatable(0f) }
    val coverAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (coverFading) 0f else 1f,
        // A short dissolve, so the grown card (the page as the card had it)
        // melts into the page as the screen lays it out.
        animationSpec = tween(220, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "peekCover",
    )
    // The card's own frame in the window, to turn the press into its pivot.
    var cardBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var shown by remember { mutableStateOf(false) }
    var exit by remember { mutableStateOf<PeekExit?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    // The image under a long press, in the same menu a page offers.
    var hitMenu by remember { mutableStateOf<BrowserHitMenu?>(null) }
    // A blocked popup, redirect or app hand-off, kept while it animates out.
    var shownActionNotice by remember { mutableStateOf<BrowserActionNotice?>(null) }
    // The browser's plain notice, kept while it animates out, as the bar does.
    var shownNotice by remember { mutableStateOf<MiniBrowserViewModel.Notice?>(null) }
    val previewLabel = stringResource(R.string.browser_preview)

    // The card's own page requests: its fullscreen video takes the whole
    // display over the card, the way the same video does in a page.
    val requests = remember(context) { PeekRequests(context) }
    DisposableEffect(requests) {
        onDispose { requests.endFullscreen() }
    }
    // Back leaves the video's full screen first, then the card, as in the
    // browser. Composed after the screen's own peek handler, so it wins.
    BackHandler(enabled = requests.isFullscreen) { requests.exitFullscreen() }

    val state by peek.viewModel.state.collectAsState()
    val blockingSettings by ContentBlocking.settings.collectAsState()
    val consentBundle = remember { ContentBlocking.consentScript(context) }
    val painted = peek.paintCount > 0 || state.progress > 0.5f || state.pageError != null
    val pageAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (painted) 1f else 0f,
        animationSpec = tween(350),
        label = "peekPage",
    )
    val cardColor = if (painted) {
        state.siteThemeColor?.takeIf { state.pageError == null } ?: zen.background
    } else {
        Color.Transparent
    }
    // The dock's glass is translucent: in the browser it composites against
    // the page's plate, painted behind the controls. Floating over the dimmed
    // spaces there is no page behind them, so each control gets that same
    // page-coloured backdrop here, and reads as it does in the dock.
    val controlBackdrop = state.siteThemeColor?.takeIf { state.pageError == null } ?: zen.background
    // The dock's own rule (see MiniBrowserScreen): the bar colour decides the
    // theme, so over a dark page the controls take the dark palette's ink.
    val controlsDark = controlBackdrop.luminance() < 0.5f

    // Most pages paint within a blink: the card waits for that, so it comes in
    // with the page already on it. Only a slow page shows the glass card
    // first, after the reveal wait, and paints into it.
    LaunchedEffect(peek.id) {
        val start = SystemClock.elapsedRealtime()
        // A long-pressed link answers the press at once: its card grows out
        // of the finger and the page dissolves in over the fog once painted.
        while (!fromLink) {
            val current = peek.viewModel.state.value
            if (peek.paintCount > 0 || current.progress > 0.5f || current.pageError != null) break
            if (SystemClock.elapsedRealtime() - start >= RevealWaitMs) break
            delay(16)
        }
        if (exit != null) return@LaunchedEffect
        shown = true
        onShown()
        if (reduceMotion) {
            scope.launch { fade.animateTo(1f, tween(200)) }
            scope.launch { scale.animateTo(1f, tween(200)) }
        } else {
            scope.launch { fade.animateTo(1f, tween(if (fromLink) 160 else 200)) }
            scope.launch {
                scale.animateTo(
                    1f,
                    spring(
                        dampingRatio = if (fromLink) 0.84f else 0.82f,
                        stiffness = if (fromLink) Spring.StiffnessLow else Spring.StiffnessMediumLow,
                    ),
                )
            }
        }
    }

    fun close() {
        if (exit != null) return
        exit = PeekExit.CLOSE
        onDismissing()
        scope.launch {
            launch { fade.animateTo(0f, tween(120, easing = LinearOutSlowInEasing)) }
            launch { scale.animateTo(if (fromLink && !reduceMotion) 0.55f else 0.92f, tween(120)) }
            delay(120)
            onClose()
        }
    }

    fun openAsPage() {
        if (exit != null) return
        exit = PeekExit.OPEN
        onDismissing()
        if (growsOnOpen) {
            // The card becomes the page: it grows over the screen while the
            // browser loads the same page underneath, and the caller lets it
            // go once that page shows.
            onOpen()
            scope.launch {
                launch { dragY = 0f }
                if (reduceMotion) {
                    grow.snapTo(1f)
                } else {
                    grow.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow))
                }
            }
            return
        }
        scope.launch {
            launch { fade.animateTo(0f, tween(120, easing = LinearOutSlowInEasing)) }
            launch { scale.animateTo(0.98f, tween(120)) }
            delay(120)
            onOpen()
        }
    }

    /** Fades the card away, then hands the preview to [action] instead of ending it. */
    fun closeThen(action: () -> Unit) {
        if (exit != null) return
        exit = PeekExit.CLOSE
        onDismissing()
        scope.launch {
            launch { fade.animateTo(0f, tween(150, easing = LinearOutSlowInEasing)) }
            launch { scale.animateTo(0.98f, tween(150)) }
            delay(150)
            action()
        }
    }

    LaunchedEffect(closeRequest) {
        if (closeRequest > 0) close()
    }

    LaunchedEffect(state.actionNotice) {
        state.actionNotice?.let { shownActionNotice = it }
    }

    LaunchedEffect(state.notice) {
        state.notice?.let { shownNotice = it }
    }

    val density = LocalDensity.current
    val downClosePx = with(density) { 120.dp.toPx() }
    val upOpenPx = with(density) { 80.dp.toPx() }
    // The drag's range is dp too: clamped in raw pixels, a slow upward drag
    // could never reach the open threshold on a dense screen.
    val upClampPx = with(density) { 140.dp.toPx() }
    val downClampPx = with(density) { 400.dp.toPx() }
    // A flick is measured in dp per second too, so it is the same gesture on
    // every screen.
    val flickPx = with(density) { 900.dp.toPx() }
    val densityContext = context

    val safeInsets = WindowInsets.safeDrawing
    val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
    val insetLeft = with(density) { safeInsets.getLeft(this, layoutDirection).toDp() }
    val insetRight = with(density) { safeInsets.getRight(this, layoutDirection).toDp() }
    val insetBottom = with(density) { safeInsets.getBottom(this).toDp() }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val safeWidth = maxWidth
        val safeHeight = maxHeight
        val cardWidth = (safeWidth - stripWidth - PeekInset * 2).coerceAtLeast(0.dp)
        val cardHeight = (safeHeight * 0.82f - PeekGroupRoom).coerceAtLeast(0.dp)
        // Grown open, the page takes the browser page's own place: under the
        // status bar, down to the screen's bottom edge, side to side, with the
        // controls hanging below the bottom edge. It keeps the card's width
        // the whole way, so it never re-wraps: it only gets taller once, as
        // opening starts, and the growth scales it up from where the card sat
        // and uncovers it downwards. The page underneath, laid out at the
        // screen's width, then dissolves in under it.
        val growing = growsOnOpen && exit == PeekExit.OPEN
        val fullWidth = safeWidth + insetLeft + insetRight
        val fullHeight = safeHeight + insetBottom
        val cardX = stripWidth + PeekInset
        val cardY = (safeHeight - cardHeight - PeekGroupRoom) / 2
        // How far the card's width has to grow to span the screen.
        val endScale = if (cardWidth > 0.dp) fullWidth / cardWidth else 1f
        val grownHeight = fullHeight / endScale
        val pageWidth = cardWidth
        val pageHeight = if (growing) grownHeight else cardHeight
        val pageX = cardX
        val pageY = cardY
        val shiftXPx = with(density) { (cardX + insetLeft).toPx() }
        val shiftYPx = with(density) { cardY.toPx() }
        val revealStartPx = with(density) { cardHeight.toPx() }
        val revealEndPx = with(density) { grownHeight.toPx() }
        val cornerStartPx = with(density) { PeekCorner.toPx() }
        val pageShape = if (growing) androidx.compose.ui.graphics.RectangleShape else shape

        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = pageX, y = pageY)
                .requiredWidth(pageWidth)
                .requiredHeight(pageHeight + PeekGroupRoom)
                // The card is the only thing a screen reader reaches while it
                // is up: one pane, read as a whole.
                .semantics {
                    this.paneTitle = previewLabel
                    isTraversalGroup = true
                }
                .onGloballyPositioned { cardBounds = it.boundsInWindow() }
                .graphicsLayer {
                    this.alpha = fade.value * coverAlpha
                    if (growing) {
                        val t = grow.value
                        val s = 1f + (endScale - 1f) * t
                        scaleX = s
                        scaleY = s
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = -shiftXPx * t
                        translationY = -shiftYPx * t
                        clip = true
                        this.shape = RevealShape(
                            height = revealStartPx + (revealEndPx - revealStartPx) * t,
                            corner = cornerStartPx * (1f - t),
                        )
                        return@graphicsLayer
                    }
                    scaleX = scale.value
                    scaleY = scale.value
                    translationY = dragY
                    val bounds = cardBounds
                    transformOrigin = if (anchor != null && bounds != null &&
                        bounds.width > 0f && bounds.height > 0f
                    ) {
                        TransformOrigin(
                            (anchor.x - bounds.left) / bounds.width,
                            (anchor.y - bounds.top) / bounds.height,
                        )
                    } else {
                        TransformOrigin.Center
                    }
                }
                // Not touchable until the card has come in.
                .then(
                    if (shown && exit == null) {
                        Modifier
                    } else {
                        Modifier.pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent().changes.forEach { it.consume() }
                                }
                            }
                        }
                    },
                ),
        ) {
            // The page is the card: no bar above it, and nothing over it.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(pageHeight)
                    .shadow(
                        elevation = if (growing) 0.dp else 24.dp,
                        shape = pageShape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = 0.35f),
                        spotColor = Color.Black.copy(alpha = 0.35f),
                    )
                    .clip(pageShape)
                    .background(cardColor),
            ) {
                // Until the page has painted, the card wears the chrome's own
                // surface instead of a white sheet, so a dark site never
                // flashes light on its way in.
                // Until the page has painted the card wears the background of
                // the page it came from, and the page then dissolves in over it.
                if (pageAlpha < 1f) {
                    Box(Modifier.matchParentSize().background(placeholderColor ?: zen.background))
                }
                key(peek.webViewGeneration) {
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = pageAlpha }) {
                    MiniBrowserWebView(
                        // After a renderer crash the replacement loads where the
                        // reader had got to, not the link the peek began with.
                        initialUrl = state.currentUrl.ifEmpty { peek.startUrl },
                        privateProfile = peek.privateProfile,
                        privateLockId = peek.privateLockId,
                        certificateExceptions = peek.permissions,
                        isAddressFocused = false,
                        // A preview is a page too: the desktop default and
                        // zoom apply to it as they do to every page.
                        desktopSite = state.requestsDesktopSite,
                        pageZoom = state.pageZoom,
                        pageThemeColor = state.siteThemeColor,
                        savedHistory = { null },
                        takePopup = { null },
                        // The card answers the page's alert/confirm/prompt
                        // itself, as iOS does: nothing may cover the preview.
                        answerJavaScriptDialogsInline = true,
                        onWebViewCreated = { peek.webView = it },
                        onWebViewReleased = { peek.webView = null },
                        onOpenPopup = { message, _ -> peek.openPopupInPlace(message) },
                        onCloseWindow = { close() },
                        // The preview has no second window and no browser around
                        // it, so everything the page asks for happens in the card
                        // and says so there, as the same requests do in a page.
                        onBlockedPopup = { url ->
                            peek.viewModel.onPopupBlocked(url) {
                                peek.webView?.loadUrl(url)
                            }
                        },
                        onBlockedRedirect = { url ->
                            peek.viewModel.onRedirectBlocked(url) {
                                peek.webView?.let { view ->
                                    AppLoadClock.mark(view)
                                    view.loadUrl(url)
                                }
                            }
                        },
                        onExternalAppRequested = { appLabel, open ->
                            peek.viewModel.onExternalAppRequested(appLabel, open)
                        },
                        onHitLongPress = { menu, _ ->
                            val link = menu.link
                            Haptics.perform(context, Haptics.Kind.LONG_PRESS)
                            // A web link peeks in the card when previews are
                            // on; with them off it gets the plain link menu,
                            // as in the main browser. An image without a link
                            // always gets the image menu a page shows.
                            if (link != null && linkPreviews) onPeekLink(link) else hitMenu = menu
                        },
                        onLoadingChange = peek.viewModel::onLoadingChange,
                        onPageLoaded = { },
                        onPageDrawn = { peek.paintCount++ },
                        onPullRefresh = { peek.webView?.reload() },
                        pullToRefreshEnabled = true,
                        onSiteThemeColorChange = peek.viewModel::onSiteThemeColorChange,
                        onCurrentUrlChange = peek.viewModel::onCurrentUrlChange,
                        onCanGoBackChange = peek.viewModel::onCanGoBackChange,
                        onCanGoForwardChange = peek.viewModel::onCanGoForwardChange,
                        onTextInputChange = peek.viewModel::onAddressTextChange,
                        onTitleChange = peek.viewModel::onCurrentTitleChange,
                        onProgressChange = peek.viewModel::onProgressChange,
                        onPageStarted = {
                            peek.viewModel.onShowingOriginalChange(false)
                            peek.viewModel.clearPageError()
                        },
                        onLoadFailed = peek.viewModel::onPageLoadFailed,
                        onRendererGone = { url ->
                            peek.viewModel.onPageLoadFailed(BrowserPageError.CRASHED, url ?: state.currentUrl)
                            peek.viewModel.onLoadingChange(false)
                            peek.webView = null
                            peek.webViewGeneration++
                        },
                        onLinkUnavailable = peek.viewModel::onLinkUnavailable,
                        requests = requests,
                        onScrollChange = { _, _ -> },
                        onFindResult = { _, _ -> },
                        blocker = peek.blocker,
                        consentBundle = consentBundle,
                        blockingSettings = blockingSettings,
                        blockingReload = peek.blockingReload,
                        forceDark = forceDark,
                        forceDarkSchedule = forceDarkSchedule,
                    )
                    }
                }

                // A link nobody can take (an app scheme with its app missing)
                // says so in the card: there is no bar under it for the
                // browser's own notice pill.
                ZenTheme(darkTheme = controlsDark, jumps = true) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = state.notice != null,
                        enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(PeekInset)
                            .widthIn(max = 420.dp),
                    ) {
                        NoticeBanner(notice = shownNotice)
                    }
                }

                // A blocked popup, a redirect or a link leaving for another app
                // says so in the card: there is no bar below it for the pill.
                ZenTheme(darkTheme = controlsDark, jumps = true) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = state.actionNotice != null,
                        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(PeekInset)
                            .widthIn(max = 420.dp),
                    ) {
                        BrowserActionNoticeBanner(
                            notice = shownActionNotice,
                            onAction = { peek.viewModel.runActionNotice(shownActionNotice) },
                            onDismiss = peek.viewModel::dismissActionNotice,
                        )
                    }
                }
            }

            Spacer(Modifier.height(PeekGap))

            // The controls float under the card. Their whole band is the
            // handle: a tap or a drag down closes, a drag up opens. The
            // buttons sit above it and keep their own taps.
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(PeekControlRow)
                    .graphicsLayer { this.alpha = if (shown) 1f else 0f },
            ) {
                Box(
                    Modifier
                        .matchParentSize()
                        // Touchable once the card has come in: a tap in the
                        // band during the reveal is no tap on anything yet.
                        .pointerInput(exit, shown) {
                            if (exit == null && shown) detectTapGestures(onTap = { close() })
                        }
                        .draggable(
                            state = rememberDraggableState { delta ->
                                if (exit == null && shown) {
                                    dragY = (dragY + delta).coerceIn(-upClampPx, downClampPx)
                                }
                            },
                            orientation = Orientation.Vertical,
                            onDragStopped = { velocity ->
                                if (exit == null && shown) {
                                    val dy = dragY
                                    if (dy > downClosePx || (dy > 0 && velocity > flickPx)) {
                                        dragY = 0f
                                        close()
                                    } else if (-dy > upOpenPx || (dy < 0 && velocity < -flickPx)) {
                                        dragY = 0f
                                        openAsPage()
                                    } else {
                                        scope.launch {
                                            animate(
                                                initialValue = dragY,
                                                targetValue = 0f,
                                                animationSpec = spring(
                                                    dampingRatio = 0.8f,
                                                    stiffness = Spring.StiffnessMediumLow,
                                                ),
                                            ) { value, _ -> dragY = value }
                                        }
                                    }
                                }
                            },
                        )
                        .clearAndSetSemantics { },
                )

                // The dock reads its ink from the theme its bar colour picks
                // (see MiniBrowserScreen): over a dark page the whole control
                // band takes the dark palette, so the glyphs stay light.
                ZenTheme(darkTheme = controlsDark, jumps = true) {
                Row(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .fillMaxWidth()
                        // Opening hands over to the browser's own bar: the
                        // card's controls fade as the card grows.
                        .graphicsLayer { alpha = 1f - grow.value },
                    horizontalArrangement = Arrangement.spacedBy(
                        PeekButtonGap,
                        Alignment.End,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PeekMoreButton(
                        peek = peek,
                        url = peek.webView?.url ?: state.currentUrl.ifEmpty { peek.startUrl }.ifEmpty { null },
                        title = state.currentTitle,
                        context = densityContext,
                        backdrop = controlBackdrop,
                        signedIn = signedIn,
                        sendTabProvider = sendTabProvider,
                        onOpenInNewPage = onOpenInNewPage?.let { action -> { closeThen(action) } },
                    )
                    PeekDockButton(
                        icon = Icons.Rounded.OpenInFull,
                        description = stringResource(openLabelRes),
                        backdrop = controlBackdrop,
                        onClick = { openAsPage() },
                    )
                    PeekDockButton(
                        icon = Icons.Rounded.Close,
                        description = stringResource(R.string.browser_close_preview),
                        backdrop = controlBackdrop,
                        onClick = { close() },
                    )
                }
                }
            }
        }
    }

    hitMenu?.let { menu ->
        val link = menu.link
        if (link != null) {
            // A link under the finger, previews off: the plain link menu the
            // browser shows, with the card's own way of following it. A link
            // that wraps an image adds the image's actions below.
            LinkMenu(
                menu = menu,
                // A card is not the browser: there is no second page and no
                // downloads behind it, so neither is offered.
                canOpenInApp = false,
                onOpenInApp = {},
                openLabelRes = R.string.browser_open_here,
                onOpenInNewPage = {
                    hitMenu = null
                    peek.webView?.loadUrl(link)
                },
                onCopy = {
                    hitMenu = null
                    copyLink(context, link)
                },
                onShare = {
                    hitMenu = null
                    shareUrl(context, link, state.currentTitle)
                },
                saveImage = false,
                onSaveImage = {},
                onOpenImageInNewPage = {
                    hitMenu = null
                    menu.image?.let { peek.webView?.loadUrl(it) }
                },
                onCopyImage = {
                    hitMenu = null
                    menu.image?.let { copyLink(context, it) }
                },
                onDismiss = { hitMenu = null },
            )
        } else {
            // An image without a link, as in a page: the card has no downloads
            // of its own, so Save is left out, and the image itself opens in
            // the card because that is the page the reader is on.
            ImageMenu(
                menu = menu,
                saveImage = false,
                onSaveImage = {},
                onOpenImageInNewPage = {
                    hitMenu = null
                    menu.image?.let { peek.webView?.loadUrl(it) }
                },
                onCopyImage = {
                    hitMenu = null
                    menu.image?.let { copyLink(context, it) }
                },
                onDismiss = { hitMenu = null },
            )
        }
    }
}

/**
 * One of the card's controls: a plain Material 3 tonal icon button, with the
 * Expressive shape change under the finger. Its own filled container keeps it
 * readable over the dimmed spaces without a plate behind it.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PeekDockButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    @Suppress("UNUSED_PARAMETER") backdrop: Color,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        // The theme's tonal container is a translucent lift; over the dimmed
        // spaces it would let them through. The chrome's own fill is solid.
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = LocalZenColors.current.chrome,
            contentColor = LocalZenColors.current.ink,
        ),
    ) {
        Icon(imageVector = icon, contentDescription = description)
    }
}

/**
 * The preview's More menu: what to do with the link rather than how to show
 * it. Open it beside this page, keep it, send it on, share it. The page's view
 * tools stay in the page's own menu. Nothing is offered without an address.
 */
@Composable
private fun PeekMoreButton(
    peek: PageSession,
    url: String?,
    title: String,
    context: Context,
    backdrop: Color,
    signedIn: Boolean,
    sendTabProvider: SendTabProvider?,
    onOpenInNewPage: (() -> Unit)?,
) {
    var expanded by remember { mutableStateOf(false) }
    var sendTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    val viewModel = peek.viewModel
    val state by viewModel.state.collectAsState()
    val essentialsState by SearchEssentialsStore.state.collectAsState()

    // The preview's own bookmark state, read the way a page's Save tile reads it.
    LaunchedEffect(viewModel) {
        val appContext = context.applicationContext
        viewModel.installBookmarks(liveBookmarkStore(appContext))
        BookmarksSaving.changes.collect { viewModel.refreshBookmarkState() }
    }
    BrowserBookmarkSheetHost(viewModel)

    Box {
        PeekDockButton(
            icon = Icons.Outlined.MoreHoriz,
            description = stringResource(R.string.browser_more),
            backdrop = backdrop,
            onClick = { if (url != null) expanded = true },
        )
        if (url != null) {
            val webPage = state.pageError == null &&
                (url.startsWith("https://") || url.startsWith("http://"))
            val canAddEssential = webPage && !peek.isPrivate &&
                essentialsState.acceptsAdditions(signedIn)
            val isEssential = essentialsState.containsCustom(url)
            val canSend = sendTabProvider != null && SendToDeviceMenu.isVisible(
                signedIn = signedIn,
                isPrivate = peek.isPrivate,
                url = url,
            )
            val bookmarkIcon = if (state.bookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder
            val keepCount = (if (webPage) 1 else 0) + (if (canAddEssential) 1 else 0) + (if (canSend) 1 else 0)
            val groupCount = (if (onOpenInNewPage != null) 1 else 0) + (if (keepCount > 0) 1 else 0) + 1
            var group = 0
            ZenMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                if (onOpenInNewPage != null) {
                    ZenMenuGroup(index = group++, count = groupCount) {
                        ZenMenuItem(
                            text = { Text(stringResource(R.string.browser_open_in_new_tab)) },
                            onClick = {
                                expanded = false
                                onOpenInNewPage()
                            },
                            index = 0,
                            count = 1,
                            leadingIcon = {
                                Icon(Icons.Outlined.AddToPhotos, contentDescription = null)
                            },
                        )
                    }
                    ZenMenuGroupGap()
                }
                if (keepCount > 0) {
                    ZenMenuGroup(index = group++, count = groupCount) {
                        var row = 0
                        if (webPage) {
                            ZenMenuItem(
                                text = {
                                    Text(
                                        stringResource(R.string.bookmark_add_to),
                                    )
                                },
                                onClick = {
                                    expanded = false
                                    // The same sheet as a page's Save tile.
                                    viewModel.beginBookmark()
                                },
                                index = row++,
                                count = keepCount,
                                leadingIcon = { Icon(bookmarkIcon, contentDescription = null) },
                                enabled = viewModel.canBookmark,
                            )
                        }
                        if (canAddEssential) {
                            ZenMenuItem(
                                text = {
                                    Text(
                                        stringResource(
                                            if (isEssential) R.string.essentials_remove else R.string.essentials_add_page,
                                        ),
                                    )
                                },
                                onClick = {
                                    expanded = false
                                    Haptics.perform(context, Haptics.Kind.SELECTION)
                                    if (isEssential) {
                                        SearchEssentialsStore.removeCustomUrl(context, url)
                                    } else {
                                        SearchEssentialsStore.addCustom(context, url, title)
                                    }
                                },
                                index = row++,
                                count = keepCount,
                                leadingIcon = {
                                    Icon(
                                        if (isEssential) Icons.Outlined.IndeterminateCheckBox else Icons.Outlined.AddBox,
                                        contentDescription = null,
                                    )
                                },
                                enabled = isEssential || !essentialsState.isFull,
                            )
                        }
                        if (canSend) {
                            ZenMenuItem(
                                text = { Text(stringResource(R.string.send_tab_title)) },
                                onClick = {
                                    expanded = false
                                    Haptics.perform(context, Haptics.Kind.SELECTION)
                                    sendTarget = url to title
                                },
                                index = row++,
                                count = keepCount,
                                leadingIcon = { Icon(Icons.Outlined.Devices, contentDescription = null) },
                            )
                        }
                    }
                    ZenMenuGroupGap()
                }
                ZenMenuGroup(index = group, count = groupCount) {
                    ZenMenuItem(
                        text = { Text(stringResource(R.string.browser_share)) },
                        onClick = {
                            expanded = false
                            shareUrl(context, url, title)
                        },
                        index = 0,
                        count = 1,
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                    )
                }
            }
        }
    }

    val provider = sendTabProvider
    val target = sendTarget
    if (provider != null && target != null) {
        SendToDeviceSheet(
            provider = provider,
            url = target.first,
            title = target.second,
            onDismiss = { sendTarget = null },
            onSent = { sendTarget = null },
        )
    }
}

/** How long a preview may stay unseen while its page loads. */
private const val RevealWaitMs = 450L

/** The top [height] pixels of a layer, with rounded corners: a growing card's page. */
private class RevealShape(private val height: Float, private val corner: Float) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline = androidx.compose.ui.graphics.Outline.Rounded(
        androidx.compose.ui.geometry.RoundRect(
            left = 0f,
            top = 0f,
            right = size.width,
            bottom = height.coerceAtMost(size.height),
            radiusX = corner,
            radiusY = corner,
        ),
    )
}

/** How small a long-pressed link's card is as it leaves the finger. */
private const val LinkStartScale = 0.08f

/**
 * A preview's page requests: it has no browser chrome around it, so it grants
 * nothing and opens no sheets. Its own page still loads and draws. Nothing it
 * asks for is left waiting on an answer that never comes — except its video's
 * fullscreen, which takes the display over the card and gives it back.
 */
private class PeekRequests(private val context: Context) : PageRequests {
    /** The video filling the display, above the card, or null. */
    private var fullscreen by mutableStateOf<Fullscreen?>(null)

    val isFullscreen: Boolean get() = fullscreen != null

    override fun askPermission(kinds: List<SitePermission>, host: String, done: (Boolean) -> Unit) =
        done(false)

    /** No sign-in dialog over the card: the request is cancelled, not left open. */
    override fun httpLogin(prompt: BrowserPrompt.HttpLogin) = prompt.dismiss()

    /** No browser downloads behind the card: the file is not saved. */
    override fun download(view: WebView, download: BrowserDownload) = Unit

    override fun askDownload(view: WebView, download: BrowserDownload) = Unit

    override fun installPageFileBridge(view: WebView) = Unit

    override fun closePageFiles() = Unit

    override fun chooseFiles(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean {
        // The page gets its "no file" now instead of waiting for a chooser
        // that never opens.
        callback.onReceiveValue(null)
        return true
    }

    /** The video takes the display, as it does in a page; the card stays under it. */
    override fun showFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        val activity = context.activity()
        if (activity == null || fullscreen != null) {
            callback.onCustomViewHidden()
            return
        }
        fullscreen = Fullscreen(activity, view, callback)
    }

    override fun hideFullscreen() = endFullscreen()

    /** The reader's Back, or the card leaving: the video goes, the card stays. */
    fun exitFullscreen() {
        val current = fullscreen ?: return
        current.callback.onCustomViewHidden()
        endFullscreen()
    }

    fun endFullscreen() {
        fullscreen?.close()
        fullscreen = null
    }
}
