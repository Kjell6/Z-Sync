package de.kjell.zencompanion.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarksSaving
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.OpenPage
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.data.TabLayout
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.browser.BrowserPages
import de.kjell.zencompanion.ui.browser.PageSession
import de.kjell.zencompanion.ui.browser.PrivateTabLock
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.components.PinDestination
import de.kjell.zencompanion.ui.components.PinDestinationModel
import de.kjell.zencompanion.ui.components.ZenIconView
import de.kjell.zencompanion.ui.motion.DragValue
import de.kjell.zencompanion.ui.sendtab.SendToDeviceMenu
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.NebelwaldBackground
import de.kjell.zencompanion.ui.theme.PrivatePageDark
import de.kjell.zencompanion.ui.theme.PrivateInk
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuGroupGap
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.zenMenuItemColors
import de.kjell.zencompanion.util.Haptics
import de.kjell.zencompanion.util.PageTitle
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * Cards this far from the deck's focus hold their picture; the others let go
 * of it once the disk can give it back. A card ahead is off screen past about
 * 1.4 cards ([PageDeckGeometry.frame]); cards behind tuck in with a sliver of
 * at least a few pixels up to about 5 cards back. One card of margin on top.
 */
private const val PICTURE_CARDS_AHEAD = 3f
private const val PICTURE_CARDS_BEHIND = 6f

/** A tapped card growing back into its page, and the deck parting around it. */
internal val DeckOpenSpring = spring<Float>(stiffness = 220f, visibilityThreshold = 0.002f)

/**
 * Where the iPhone's app switcher puts its cards, as one pure calculation, so
 * the page can land exactly on its card without measuring anything (port of
 * iOS `PageDeckGeometry`). A card is the page alone: below the status bar and
 * down to where the bar starts. The
 * focused card sits right of the middle; each card further right lies on top
 * and runs away quickly, each further left tucks in behind.
 */
internal class PageDeckGeometry(
    val screen: Size,
    val count: Int,
    /** The strip under the page, behind the bar: no part of a card. */
    private val bottomBand: Float,
    /** The status bar's strip above the page: no part of a card either. */
    private val topBand: Float = 0f,
    /** Pixels per dp, for the room kept clear around the focused card. */
    density: Float = 1f,
) {
    private val pageHeight = max(0f, screen.height - bottomBand - topBand)
    private val headerReserve = HeaderReserveDp * density
    private val dockReserve = DockReserveDp * density

    /**
     * The largest scale at which the card still fits between its name and the
     * overview's buttons. Only a short screen needs it: a phone held sideways,
     * where the usual scale ran the card under the buttons.
     */
    private val fitScale =
        if (pageHeight > 0f) max(0.3f, (screen.height - headerReserve - dockReserve) / pageHeight) else FocusScale
    private val focusScale = min(FocusScale, fitScale)

    /**
     * The usual place while the card clears its name and the buttons there,
     * otherwise the middle of the room between them. A short window can need
     * the move before the card has to shrink.
     */
    private val middleY: Float = run {
        val usual = screen.height * Middle
        val half = pageHeight * focusScale / 2f
        val clears = usual - half >= headerReserve && usual + half <= screen.height - dockReserve
        if (clears) usual else (headerReserve + screen.height - dockReserve) / 2f
    }

    val cardSize = Size(screen.width * focusScale, pageHeight * focusScale)

    /**
     * How far a card is lifted before it leaves without a flick: iOS takes
     * 22 % of a card's height (`OpenPagesOverview.swift`, `releaseLift`). Its
     * card runs from under the status bar to the screen's bottom edge, while
     * this deck's stops above the bar; 22 % of that shorter card is a shorter
     * lift, and a slow drag iOS drops back would close a tab here. So the
     * distance is the one iOS would ask for on this screen.
     */
    val throwDistance: Float = max(0f, screen.height - topBand) * focusScale * LiftThrowShare

    /** Where a page sits at full size. */
    val pageFrame = Rect(0f, topBand, screen.width, topBand + pageHeight)

    /** [cards] is fractional while one leaves, so the deck's end moves with it. */
    fun frame(index: Float, focus: Float, cards: Float = count.toFloat()): Rect {
        val offset = index - focus
        val scale = focusScale + ScaleStep * offset.coerceIn(-4f, 2f)
        val width = screen.width * scale
        val height = pageHeight * scale
        val left = screen.width * left(min(3f, offset)) + endShift(focus, cards)
        val top = middleY - height / 2
        return Rect(left, top, left + width, top + height)
    }

    /** With nothing on top of it the last card moves to the true middle. */
    private fun endShift(focus: Float, cards: Float): Float {
        val last = max(0f, cards - 1f)
        val near = (1f - (last - focus)).coerceIn(0f, 1f)
        val eased = near * near * (3f - 2f * near)
        val centered = (screen.width - cardSize.width) / 2f
        return (centered - screen.width * RestingLeft) * eased
    }

    private fun left(offset: Float): Float = if (offset < 0f) {
        RestingLeft + BehindSpread * (BehindGrowth.pow(offset) - 1f)
    } else {
        RestingLeft + AheadSpread * (AheadGrowth.pow(offset) - 1f)
    }

    companion object {
        const val FocusScale = 0.6875f
        private const val ScaleStep = 0.0105f
        private const val RestingLeft = 0.29f
        private const val BehindSpread = 0.369f
        private const val BehindGrowth = 2.39f
        private const val AheadSpread = 0.3876f
        private const val AheadGrowth = 2.29f
        /** A little below the screen's middle: a card is the page alone, shorter than the screen. */
        private const val Middle = 0.52f
        /** Kept clear above the focused card for its icon and name. */
        private const val HeaderReserveDp = 44f
        /** Kept clear below it for the overview's buttons. */
        private const val DockReserveDp = 100f
        /** The share of a card's height iOS makes a lift leave without a flick. */
        private const val LiftThrowShare = 0.22f
    }
}

/** How round this display's corners are, where the system says. */
@Composable
internal fun rememberDisplayCornerPx(): Float {
    val view = LocalView.current
    return remember(view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
        } else {
            0f
        }
    }
}

/**
 * Gentler than the display's own curve scaled down with the card: a page's
 * header sits right in the top corners and would be cut off.
 */
@Composable
internal fun rememberDeckCardCornerPx(): Float {
    val display = rememberDisplayCornerPx()
    val least = with(LocalDensity.current) { 14.dp.toPx() }
    return max(least, display * PageDeckGeometry.FocusScale * CardCornerShare)
}

private const val CardCornerShare = 0.8f

private enum class DeckDrag { SIDEWAYS, UP, IGNORED }

private enum class DeckTouch { TAP, DRAG, LIFTED }

/**
 * Every open page as a card, the way the iPhone shows its running apps. The
 * deck slides sideways under the finger and comes to rest on a card. A card
 * opens with a tap and closes when it is pulled up; long press has the rest.
 */
@Composable
internal fun OpenPagesOverview(
    pages: BrowserPages,
    openPages: List<OpenPage>,
    activeId: String?,
    /** Signed out a card offers no "Pin to space": there is nowhere to pin. */
    signedIn: Boolean,
    spaces: List<ZenSpaces.ZenSpace>,
    /** Folders are offered only when the save lands as a pinned tab. */
    saveKind: SaveKind,
    /** The app switcher (default) or a two-column grid of the same pages. */
    tabLayout: TabLayout = TabLayout.APP_SWITCHER,
    /** Where the grid's cells are, for the page to fly into and out of. */
    gridFrames: GridCardFrames = remember { GridCardFrames() },
    /** The card the page itself stands in for right now. */
    hiddenCardId: String?,
    /** The card growing back into its page, and how far it has got. */
    expandingCardId: String?,
    expansion: () -> Float,
    /** A page that is not part of the deck yet. */
    excludedCardId: String?,
    /** 0 with only the page on screen, 1 with the deck fully there. */
    reveal: () -> Float,
    /**
     * Cards that lie on top of the page's own card wait until it has landed:
     * the page flies above the deck and could not pass under them.
     */
    aheadReveal: () -> Float,
    /** Status bar height: the page, and so each card, starts below it. */
    topInsetPx: Float,
    /** The strip under the page, behind the bar: no part of a card. */
    bottomBandPx: Float,
    onOpen: (OpenPage) -> Unit,
    onPin: (OpenPage, PinDestination) -> Unit,
    onShare: (OpenPage) -> Unit,
    /** Opens the bookmark sheet for a card's page. */
    onBookmark: (OpenPage) -> Unit,
    /** Opens the device list for a card's page. */
    onSendToDevice: (OpenPage) -> Unit,
) {
    val zen = LocalZenColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The spaces behind the browser: the deck and they are one row.
    val drawer = LocalSpacesDrawer.current
    // Read inside the gesture's long-lived loop, so it always sees the current one.
    val currentDrawer by rememberUpdatedState(drawer)
    // The card under the deck moves while the spaces come and go; a finger on
    // the deck is read in root coordinates, where that move does not show.
    var deckCoordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // Fixed when the deck comes up: like the running apps, the deck reorders
    // only the next time it opens, never under the finger or a tapped card.
    val order = remember { pages.store.deckOrder().filter { it.id != excludedCardId }.map { it.id } }
    // Gone from the deck in the very frame the others have closed the gap.
    val closed = remember { mutableStateListOf<String>() }
    // The deck's own numbers, written by the finger in the event that moved
    // it: a card is where the finger is on the next frame, exactly as iOS
    // assigns its @State in the drag.
    val focus = remember {
        DragValue(
            (order.indexOf(activeId).takeIf { it >= 0 } ?: (order.size - 1).coerceAtLeast(0)).toFloat(),
        )
    }
    var liftedId by remember { mutableStateOf<String?>(null) }
    /**
     * The card a fling's spring is still settling on, while one is. A spring
     * left to run would carry the cards on inside the browser card while the
     * spaces move it aside, so the drawer ends it here ([stopDeckSettle]).
     */
    var settleTarget by remember { mutableStateOf<Float?>(null) }
    /** The card already on its way out: nothing may throw a second one after it. */
    var throwingId by remember { mutableStateOf<String?>(null) }
    val lift = remember { DragValue(0f) }
    /** How far the other cards have closed the gap the lifted one will leave. */
    val gap = remember { DragValue(0f) }
    var menuCardId by remember { mutableStateOf<String?>(null) }

    val open = openPages.filter { it.id != excludedCardId && it.id !in closed }
    // The grid lays the cards out in the deck's order today, the page in use
    // among them, not the store's own order.
    val knownOpen = order.mapNotNull { id -> open.firstOrNull { it.id == id } }
    val orderedOpen = knownOpen + open.filter { it.id !in order }
    if (tabLayout == TabLayout.GRID) {
        OpenPagesGrid(
            pages = pages,
            openPages = orderedOpen,
            activeId = activeId,
            hiddenCardId = hiddenCardId,
            expandingCardId = expandingCardId,
            expansion = expansion,
            gridFrames = gridFrames,
            reveal = reveal,
            topInsetPx = topInsetPx,
            bottomBandPx = bottomBandPx,
            spaces = spaces,
            canPin = signedIn && spaces.isNotEmpty(),
            signedIn = signedIn,
            pinsIntoFolders = saveKind == SaveKind.PINNED,
            onOpen = onOpen,
            onPin = onPin,
            onShare = onShare,
            onBookmark = onBookmark,
            onSendToDevice = onSendToDevice,
        )
        return
    }
    val known = order.mapNotNull { id -> open.firstOrNull { it.id == id } }
    // A popup can arrive while the deck is up; it is the newest.
    val cards = known + open.filter { it.id !in order }
    val lifted = cards.indexOfFirst { it.id == liftedId }.takeIf { it >= 0 }

    LaunchedEffect(cards.size) {
        val last = (cards.size - 1).coerceAtLeast(0).toFloat()
        if (focus.value > last) {
            settleTarget = null
            focus.snap(last)
        }
    }

    /** Ends a fling still on its way, on the card it was going to. */
    fun stopDeckSettle() {
        val target = settleTarget ?: return
        settleTarget = null
        focus.snap(target)
    }

    // A flick can still be settling when the spaces are grabbed: the deck ends
    // it at once, so the cards do not glide on inside the browser card while
    // the drawer slides it aside. Watched as a snapshot flow, so a swipe never
    // recomposes the deck.
    LaunchedEffect(drawer) {
        val spaces = drawer ?: return@LaunchedEffect
        snapshotFlow { spaces.isTracking || spaces.isOpen }
            .filter { it }
            .collect { stopDeckSettle() }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .semantics { isTraversalGroup = true },
    ) {
        val deck = PageDeckGeometry(
            Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
            cards.size,
            bottomBandPx,
            topInsetPx,
            LocalDensity.current.density,
        )
        val density = LocalDensity.current
        val cardWidth = with(density) { deck.cardSize.width.toDp() }
        val cardHeight = with(density) { deck.cardSize.height.toDp() }
        val current by rememberUpdatedState(cards)
        val currentLifted by rememberUpdatedState(lifted)
        val interactive = expandingCardId == null

        // A card changed shape (the screen turned): a page drawn at the old
        // shape would be squeezed into this one and its content would show at
        // the wrong scale. Draw the pages again at the card they now stand in;
        // this waits for their views to lay out at that size, since a picture
        // asked for sooner is the page not drawn yet, white over all of it.
        LaunchedEffect(deck.cardSize) {
            pages.refreshShots(deck.cardSize.width, deck.cardSize.height)
        }

        fun focusAfterClosing(index: Int, count: Int): Float {
            var target = kotlin.math.round(focus.value)
            if (index < target) target -= 1f
            return target.coerceIn(0f, max(0, count - 2).toFloat())
        }

        /** The card leaves over the top and the others take its place, in one move. */
        fun throwAway(page: OpenPage, velocity: Float = 0f) {
            // One card per throw: a second finger, or a gesture that started
            // before the first card was gone, must not close another page.
            if (throwingId != null) return
            val list = current
            val index = list.indexOfFirst { it.id == page.id }
            if (index < 0) return
            throwingId = page.id
            liftedId = page.id
            // The throw takes the deck's focus over; no fling is left to end.
            settleTarget = null
            scope.launch {
                try {
                    launch { gap.animateTo(1f, spring(stiffness = 500f, visibilityThreshold = 0.002f)) }
                    lift.animateTo(
                        -deck.screen.height,
                        spring(stiffness = 500f, visibilityThreshold = 4f),
                        initialVelocity = velocity,
                    )
                    val target = focusAfterClosing(index, list.size)
                    closed.add(page.id)
                    liftedId = null
                    lift.snap(0f)
                    gap.snap(0f)
                    focus.snap(target)
                    pages.close(page.id)
                } finally {
                    throwingId = null
                }
            }
        }

        val heldSpan = max(deck.screen.width * 0.5f, 1f)
        // A throw upwards: the same 700 points per second iOS asks for, in
        // this screen's pixels. The old 2200 px/s threshold was a different
        // flick on every density.
        val throwVelocity = with(density) { 700.dp.toPx() }

        // The deck's backdrop: the Nebelwald fog, which comes in with the deck.
        // While a card grows into its page the page stays hidden behind it:
        // only the strips above and below the page, which are no part of a
        // card, let the page's own show through as the deck goes.
        Box(Modifier.fillMaxSize()) {
            NebelwaldBackground(
                modifier = Modifier
                    .fillMaxSize()
                    // Read in the draw phase: the deck's reveal never recomposes
                    // the backdrop, it only repaints it.
                    .graphicsLayer { alpha = reveal() },
                dark = zen.isDark,
            )
            if (expandingCardId != null) {
                // The growing card needs the page gone underneath it, so the
                // strip it covers is the backdrop at full strength. Whole
                // pixels: two layers meeting on a fractional edge both blend
                // it, and the page below shows through as a hairline.
                val top = kotlin.math.round(deck.pageFrame.top)
                val bottom = kotlin.math.round(deck.pageFrame.bottom)
                NebelwaldBackground(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            clipRect(top = top, bottom = bottom) {
                                this@drawWithContent.drawContent()
                            }
                        },
                    dark = zen.isDark,
                )
            }
        }

        if (openPages.isEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 40.dp)
                    .graphicsLayer { alpha = reveal() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.kept_empty_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = zen.ink,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.kept_empty_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = zen.ink.copy(alpha = 0.65f),
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                )
            }
        }

        // One finger, one decision: sideways moves the deck, up lifts the card
        // under the finger. Both follow the finger and hand its speed on. While
        // a card grows into its page nothing is caught here.
        Box(
            Modifier
                .fillMaxSize()
                .onPlaced { deckCoordinates = it }
                .then(
                    if (interactive) {
                        Modifier.pointerInput(deck.screen, deck.count) {
                            try {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (reveal() < 0.99f) return@awaitEachGesture
                                    fun rootOf(position: Offset): Offset =
                                        deckCoordinates?.localToRoot(position) ?: position
                                    val list = current
                                    val touchedIndex = list.indices.reversed().firstOrNull { index ->
                                        deck.frame(index.toFloat(), focus.value).contains(down.position)
                                    }
                                    val downRoot = rootOf(down.position)
                                    val velocity = VelocityTracker()
                                    velocity.addPosition(down.uptimeMillis, downRoot)
                                    var travelled = Offset.Zero
                                    val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                        var result = DeckTouch.TAP
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id }
                                            // The system took the touch away: neither
                                            // a tap nor a hold.
                                            if (event.isSystemCancel()) {
                                                result = DeckTouch.LIFTED
                                                break
                                            }
                                            if (change == null) {
                                                result = DeckTouch.LIFTED
                                                break
                                            }
                                            velocity.addPosition(change.uptimeMillis, rootOf(change.position))
                                            travelled = change.position - down.position
                                            if (!change.pressed) {
                                                result = DeckTouch.TAP
                                                break
                                            }
                                            if (travelled.getDistance() > viewConfiguration.touchSlop) {
                                                change.consume()
                                                result = DeckTouch.DRAG
                                                break
                                            }
                                        }
                                        result
                                    }
                                    if (outcome == null) {
                                        // Held still: the card's menu.
                                        touchedIndex?.let {
                                            Haptics.perform(context, Haptics.Kind.SELECTION)
                                            menuCardId = list[it].id
                                        }
                                        while (true) {
                                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                            change.consume()
                                            if (!change.pressed) break
                                        }
                                        return@awaitEachGesture
                                    }
                                    if (outcome == DeckTouch.TAP) {
                                        touchedIndex?.let { index ->
                                            settleTarget = null
                                            scope.launch { focus.animateTo(index.toFloat(), DeckOpenSpring) }
                                            onOpen(list[index])
                                        }
                                        return@awaitEachGesture
                                    }
                                    if (outcome != DeckTouch.DRAG) return@awaitEachGesture

                                    val axis = when {
                                        abs(travelled.x) > abs(travelled.y) -> DeckDrag.SIDEWAYS
                                        // A card already leaving is not lifted again.
                                        touchedIndex != null && throwingId == null -> DeckDrag.UP
                                        else -> DeckDrag.IGNORED
                                    }
                                    val startFocus = focus.value
                                    // The last card; with no cards the empty overview's own place.
                                    val last = (list.size - 1).coerceAtLeast(0).toFloat()
                                    if (axis == DeckDrag.UP) liftedId = list[touchedIndex!!].id
                                    // The finger has the deck again: a fling still
                                    // settling is over.
                                    settleTarget = null
                                    var pulledAway = false
                                    // This finger went on from the last card into the
                                    // spaces: the drawer is the one moving now.
                                    var pulledDrawer = false
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id }
                                        if (event.isSystemCancel()) {
                                            pulledAway = true
                                            break
                                        }
                                        if (change == null) {
                                            pulledAway = true
                                            break
                                        }
                                        if (!change.pressed) break
                                        change.consume()
                                        velocity.addPosition(change.uptimeMillis, rootOf(change.position))
                                        val moved = change.position - down.position
                                        when (axis) {
                                            DeckDrag.SIDEWAYS -> {
                                                // Past the last card the finger runs on into the
                                                // spaces, which come with it as one row.
                                                val rootX = rootOf(change.position).x
                                                val pull = (startFocus - last) * heldSpan - (rootX - downRoot.x)
                                                val spaces = currentDrawer
                                                // Once the spaces move, the swipe is
                                                // theirs: a finger on the deck must not
                                                // page it behind a card already sliding
                                                // aside, and must not track them twice.
                                                val spacesTakeSwipe =
                                                    spaces != null && (spaces.isTracking || spaces.progress > 0f)
                                                if (spaces != null && (pulledDrawer || pull > 0f)) {
                                                    pulledDrawer = true
                                                    focus.snap(last)
                                                    spaces.track(pull.coerceAtLeast(0f))
                                                } else if (!spacesTakeSwipe) {
                                                    val raw = startFocus - moved.x / heldSpan
                                                    val banded = when {
                                                        raw < 0f -> raw * 0.3f
                                                        raw > last -> last + (raw - last) * 0.3f
                                                        else -> raw
                                                    }
                                                    // The finger's own position, in this frame:
                                                    // no coroutine between the two, so a busy
                                                    // frame cannot make the deck jump back.
                                                    focus.snap(banded)
                                                }
                                            }
                                            DeckDrag.UP -> {
                                                // Up is one to one. Down gives a little and comes back.
                                                val height = moved.y
                                                val shown = if (height < 0f) {
                                                    height
                                                } else {
                                                    with(density) { 70.dp.toPx() } *
                                                        (1f - exp(-height / with(density) { 140.dp.toPx() }))
                                                }
                                                val closing = (max(0f, -shown) / max(deck.cardSize.height * 0.75f, 1f)).coerceAtMost(0.4f)
                                                lift.snap(shown)
                                                gap.snap(closing)
                                            }
                                            DeckDrag.IGNORED -> Unit
                                        }
                                    }
                                    if (pulledAway) return@awaitEachGesture
                                    val speed = velocity.calculateVelocity()
                                    when (axis) {
                                        DeckDrag.SIDEWAYS -> {
                                            val spaces = currentDrawer
                                            if (spaces != null && pulledDrawer && spaces.isTracking) {
                                                // The finger lets the spaces go; the deck rests on
                                                // its last card, with no coast of its own.
                                                spaces.endTracking(-speed.x)
                                                focus.snap(last)
                                            } else if (spaces != null && (spaces.isTracking || spaces.progress > 0f)) {
                                                // The spaces own this swipe and settle it
                                                // themselves: no fling of the deck's own.
                                            } else {
                                                val cardsPerSecond = -speed.x / heldSpan
                                                val settled = kotlin.math.round(focus.value)
                                                val coasted = kotlin.math.round(focus.value + cardsPerSecond * 0.18f)
                                                val target = coasted.coerceIn(settled - 4f, settled + 4f).coerceIn(0f, last)
                                                // Told to the spaces, so opening them ends
                                                // this glide on the card it was going to.
                                                val mine = target
                                                settleTarget = mine
                                                scope.launch {
                                                    try {
                                                        focus.animateTo(
                                                            target,
                                                            spring(stiffness = 220f, visibilityThreshold = 0.002f),
                                                            initialVelocity = cardsPerSecond,
                                                        )
                                                    } finally {
                                                        if (settleTarget == mine) settleTarget = null
                                                    }
                                                }
                                            }
                                        }
                                        DeckDrag.UP -> {
                                            val page = list[touchedIndex!!]
                                            val thrown = speed.y < -throwVelocity
                                            // iOS's distance rule, at this screen's
                                            // card height: past it the card leaves.
                                            val far = lift.value < -deck.throwDistance
                                            if (lift.value < 0f && (thrown || far)) {
                                                Haptics.perform(context, Haptics.Kind.SELECTION)
                                                throwAway(page, speed.y)
                                            } else {
                                                scope.launch {
                                                    launch { gap.animateTo(0f, spring(stiffness = 400f, visibilityThreshold = 0.002f)) }
                                                    lift.animateTo(
                                                        0f,
                                                        spring(dampingRatio = 0.62f, stiffness = 400f, visibilityThreshold = 1f),
                                                        initialVelocity = speed.y,
                                                    )
                                                    liftedId = null
                                                }
                                            }
                                        }
                                        DeckDrag.IGNORED -> Unit
                                    }
                                }
                            } finally {
                                // A drag the system takes away (a rotation, a
                                // second finger, the app leaving) never reports
                                // its end: the deck goes back to rest instead of
                                // keeping a card half lifted. A card already
                                // thrown away finishes its own way out.
                                if (liftedId != null && throwingId == null) {
                                    liftedId = null
                                    lift.snap(0f)
                                    gap.snap(0f)
                                }
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
        ) {
            cards.forEachIndexed { index, page ->
                androidx.compose.runtime.key(page.id) {
                    val closing = lifted != null && index != lifted
                    val isExpanding = page.id == expandingCardId
                    fun place(): Float = if (closing && index > lifted!!) index - gap.value else index.toFloat()
                    fun deckFocus(): Float {
                        if (!closing) return focus.value
                        val closedFocus = focusAfterClosing(lifted!!, cards.size)
                        return focus.value + (closedFocus - focus.value) * gap.value
                    }
                    OpenPageCard(
                        page = page,
                        pages = pages,
                        isCurrent = page.id == activeId,
                        hidesPicture = page.id == hiddenCardId,
                        isExpanding = isExpanding,
                        expansion = expansion,
                        isFrontCard = index == cards.size - 1,
                        width = cardWidth,
                        height = cardHeight,
                        offset = { place() - deckFocus() },
                        reveal = reveal,
                        menuOpen = menuCardId == page.id,
                        onMenuOpen = { menuCardId = page.id },
                        onMenuDismiss = { menuCardId = null },
                        onOpen = {
                            settleTarget = null
                            scope.launch { focus.animateTo(index.toFloat(), DeckOpenSpring) }
                            onOpen(page)
                        },
                        spaces = spaces,
                        canPin = signedIn && spaces.isNotEmpty(),
                        pinsIntoFolders = saveKind == SaveKind.PINNED,
                        onClose = {
                            menuCardId = null
                            throwAway(page)
                        },
                        onPin = { onPin(page, it) },
                        onShare = { onShare(page) },
                        onBookmark = { onBookmark(page) },
                        onSendToDevice = sendToDevice(page, signedIn) { onSendToDevice(page) },
                        modifier = Modifier
                            .zIndex(index.toFloat())
                            .graphicsLayer {
                                val focused = deckFocus()
                                val spot = place()
                                // A lifted card already counts as gone for the deck's end,
                                // so the others settle once instead of moving again.
                                val resting = deck.frame(spot, focused, max(1f, deck.count - gap.value))
                                val grown = if (isExpanding) expansion() else 0f
                                val left = resting.left * (1f - grown)
                                // Grown all the way, the card is the page: below the status bar.
                                val top = resting.top + (deck.pageFrame.top - resting.top) * grown
                                val frameWidth = resting.width + (deck.screen.width - resting.width) * grown
                                val frameHeight = resting.height + (deck.pageFrame.height - resting.height) * grown
                                val shown = if (spot > focused) min(reveal(), aheadReveal()) else reveal()
                                val away = spot - focused
                                val aside = if (abs(away) < 0.01f || grown > 0f) {
                                    0f
                                } else {
                                    (if (away < 0f) -1f else 1f) * deck.screen.width * 0.75f * (1f - shown)
                                }
                                val scale = frameWidth / max(deck.cardSize.width, 1f)
                                scaleX = scale
                                scaleY = scale
                                translationX = left + frameWidth / 2f - deck.cardSize.width / 2f + aside
                                translationY = top + frameHeight / 2f - deck.cardSize.height / 2f +
                                    (if (page.id == liftedId) lift.value else 0f)
                            },
                    )
                }
            }
        }

        // The grip on the cards' right edge: the deck and the spaces are one
        // row, and the finger goes on from the last card into them.
        if (drawer != null && interactive) {
            OverviewDrawerGrip(
                drawer = drawer,
                reveal = reveal,
                bottomBandPx = bottomBandPx,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * The grip on the cards' right edge, the deck's and the grid's alike: the
 * cards and the spaces are one row, so the finger goes on from them into the
 * spaces. Only once the overview has come to rest, like the deck's gestures.
 */
@Composable
private fun OverviewDrawerGrip(
    drawer: SpacesDrawerState,
    reveal: () -> Float,
    /** The strip under the page: the grip centres over the cards, above it. */
    bottomBandPx: Float,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val currentReveal by rememberUpdatedState(reveal)
    val settled by remember { derivedStateOf { currentReveal() >= 0.99f } }
    if (!settled) return
    DrawerGrip(
        drawer = drawer,
        modifier = modifier
            .offset(y = with(density) { -(bottomBandPx / 2f).toDp() })
            .zIndex(20f),
    )
}

/**
 * The open pages as Safari's tab grid: two columns of page cards that scroll
 * down, each its picture, its name under it and its own close button. A long
 * press offers the deck's own actions (pin, copy, share, close). The app
 * switcher's deck and its gestures are left as they are.
 */
@Composable
private fun OpenPagesGrid(
    pages: BrowserPages,
    openPages: List<OpenPage>,
    activeId: String?,
    /**
     * The card the page itself stands in for: its cell keeps its place, empty,
     * while the page flies into it.
     */
    hiddenCardId: String?,
    /** The tapped card, growing out of its cell into the page. */
    expandingCardId: String?,
    expansion: () -> Float,
    gridFrames: GridCardFrames,
    reveal: () -> Float,
    /** Status bar height: the page starts below it. */
    topInsetPx: Float,
    /** The strip under the page, so the grid ends above the dock. */
    bottomBandPx: Float,
    spaces: List<ZenSpaces.ZenSpace>,
    /** Signed in and with spaces, the menu offers "Pin to space". */
    canPin: Boolean,
    /** Signed in: a web page's menu offers "Send to Device". */
    signedIn: Boolean,
    pinsIntoFolders: Boolean,
    onOpen: (OpenPage) -> Unit,
    onPin: (OpenPage, PinDestination) -> Unit,
    onShare: (OpenPage) -> Unit,
    /** Opens the bookmark sheet for a card's page. */
    onBookmark: (OpenPage) -> Unit,
    /** Opens the device list for a card's page. */
    onSendToDevice: (OpenPage) -> Unit,
) {
    val zen = LocalZenColors.current
    val density = LocalDensity.current
    // The spaces behind the browser: the grid and they are one row, as the
    // deck and they are.
    val drawer = LocalSpacesDrawer.current
    // The card whose menu is up, as in the deck.
    var menuCardId by remember { mutableStateOf<String?>(null) }
    // Every page keeps its cell, the one the page floats over too: the page
    // lands in it, and the cells around it must not move up to fill it.
    val cells = openPages
    // The grid lands on the page in use: it can be taller than a screen, and
    // the card that matters must not wait below the fold when it comes up.
    val gridState = rememberLazyGridState()
    val pageInUse = cells.indexOfFirst { it.id == activeId }
    LaunchedEffect(Unit) {
        if (pageInUse >= 0) gridState.scrollToItem(pageInUse)
    }
    val cellPadding = 16.dp
    val cellSpacing = 12.dp
    Box(Modifier.fillMaxSize().onGloballyPositioned { gridFrames.grid = it }) {
        NebelwaldBackground(
            modifier = Modifier
                .fillMaxSize()
                // While a card grows into its page the fog stays whole behind
                // it; the page takes over in a cut once the card is there.
                .graphicsLayer { alpha = if (expandingCardId != null) 1f else reveal() },
            dark = zen.isDark,
        )
        if (cells.isEmpty()) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 40.dp)
                    .graphicsLayer { alpha = reveal() },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.kept_empty_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = zen.ink,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.kept_empty_message),
                    style = MaterialTheme.typography.bodyLarge,
                    color = zen.ink.copy(alpha = 0.65f),
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding(),
                contentPadding = PaddingValues(
                    start = cellPadding,
                    end = cellPadding,
                    // Clear of the Settings button that waits in the corner
                    // (44 dp, 8 dp under the status bar): the first row's close
                    // buttons must stay tappable, never open Settings.
                    top = 64.dp,
                    // Clear of the dock the overview draws at the bottom.
                    bottom = with(density) { bottomBandPx.toDp() } + 104.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(cellSpacing),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(cells, key = { it.id }) { page ->
                    GridPageCard(
                        // The cards after a closed one move up into its place.
                        modifier = Modifier.animateItem(),
                        page = page,
                        pages = pages,
                        // A card on its way to being the page is not the page.
                        isCurrent = page.id == activeId && page.id != expandingCardId,
                        alpha = reveal,
                        // The page itself, or its growing card, stands in for
                        // the picture while it is on its way.
                        hidesPicture = page.id == hiddenCardId || page.id == expandingCardId,
                        gridFrames = gridFrames,
                        spaces = spaces,
                        canPin = canPin,
                        pinsIntoFolders = pinsIntoFolders,
                        menuOpen = menuCardId == page.id,
                        onMenuOpen = { menuCardId = page.id },
                        onMenuDismiss = { menuCardId = null },
                        onOpen = {
                            menuCardId = null
                            onOpen(page)
                        },
                        onPin = { destination -> onPin(page, destination) },
                        onShare = { onShare(page) },
                        onBookmark = { onBookmark(page) },
                        onSendToDevice = sendToDevice(page, signedIn) { onSendToDevice(page) },
                        onClose = {
                            menuCardId = null
                            pages.close(page.id)
                        },
                    )
                }
            }
        }
        val flying = expandingCardId?.let { id -> cells.firstOrNull { it.id == id } }
        val from = remember(expandingCardId) { expandingCardId?.let(gridFrames::bounds) }
        if (flying != null && from != null) {
            GridCardFlight(
                page = flying,
                pages = pages,
                from = from,
                to = gridFrames.grid?.size?.let {
                    Rect(0f, topInsetPx, it.width.toFloat(), it.height - bottomBandPx)
                } ?: from,
                cornerPx = with(density) { GridCardCorner.toPx() },
                expansion = expansion,
            )
        }
        // The same one-row gesture as the deck's: the cards and the spaces
        // behind them, so a swipe off their right edge pulls the spaces in.
        if (drawer != null) {
            OverviewDrawerGrip(
                drawer = drawer,
                reveal = reveal,
                bottomBandPx = bottomBandPx,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/** A grid card's corner on screen. */
internal val GridCardCorner = 14.dp

/**
 * Where the grid's cells are, for the browser to fly its page into and out
 * of. Plain fields, not state: the cells write them on every scroll, and only
 * the start of a flight reads them.
 */
internal class GridCardFrames {
    var grid: LayoutCoordinates? = null
    val cells = mutableMapOf<String, LayoutCoordinates>()

    /** A cell's picture in the grid's own space (the browser's screen), unclipped. */
    fun bounds(id: String): Rect? {
        val grid = grid ?: return null
        val cell = cells[id] ?: return null
        if (!grid.isAttached || !cell.isAttached) return null
        return grid.localBoundingBoxOf(cell, clipBounds = false).takeIf { it.width > 1f }
    }
}

/**
 * A tapped grid card growing out of its cell into the whole page. The picture
 * keeps the page's shape and its top edge, so the cell's crop opens up into
 * the full page as the card grows; the live page takes over under it.
 */
@Composable
private fun GridCardFlight(
    page: OpenPage,
    pages: BrowserPages,
    from: Rect,
    to: Rect,
    cornerPx: Float,
    expansion: () -> Float,
) {
    val surface = MaterialTheme.colorScheme.surface
    val session = remember(page.id) { pages.session(page.id) }
    fun rect(): Rect {
        val t = expansion()
        return Rect(
            from.left + (to.left - from.left) * t,
            from.top + (to.top - from.top) * t,
            from.right + (to.right - from.right) * t,
            from.bottom + (to.bottom - from.bottom) * t,
        )
    }
    Box(
        Modifier
            .offset { rect().let { IntOffset(it.left.roundToInt(), it.top.roundToInt()) } }
            .layout { measurable, _ ->
                val r = rect()
                val w = r.width.roundToInt().coerceAtLeast(1)
                val h = r.height.roundToInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                shape = RoundedCornerShape(cornerPx * (1f - expansion()))
                clip = true
            },
    ) {
        Box(
            Modifier.layout { measurable, constraints ->
                val w = constraints.maxWidth
                // The page's own shape at this width: never shorter than the box.
                val pageHeight = if (to.width > 0f) (w * to.height / to.width).roundToInt() else constraints.maxHeight
                val placeable = measurable.measure(Constraints.fixed(w, max(constraints.maxHeight, pageHeight)))
                layout(w, constraints.maxHeight) { placeable.place(0, 0) }
            },
        ) {
            if (page.isPrivate) {
                PrivatePageCover()
            } else {
                OpenPageShot(page = page, session = session, surface = surface)
            }
        }
    }
}

/** One page in the grid: its picture, its name and its close button. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridPageCard(
    modifier: Modifier = Modifier,
    page: OpenPage,
    pages: BrowserPages,
    isCurrent: Boolean,
    /**
     * The cell's share of the overview's fade, read in the draw phase: the
     * tapped card keeps 1 while the rest go.
     */
    alpha: () -> Float,
    /** The page, or its growing card, is on its way into or out of this cell. */
    hidesPicture: Boolean,
    gridFrames: GridCardFrames,
    spaces: List<ZenSpaces.ZenSpace>,
    canPin: Boolean,
    pinsIntoFolders: Boolean,
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onOpen: () -> Unit,
    onPin: (PinDestination) -> Unit,
    onShare: () -> Unit,
    onBookmark: () -> Unit,
    /** Null when the page cannot be sent: signed out, private, not a web page. */
    onSendToDevice: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val zen = LocalZenColors.current
    val surface = MaterialTheme.colorScheme.surface
    val session = remember(page.id) { pages.session(page.id) }
    val title = when {
        // A private page keeps its site to itself: one name for all of them.
        page.isPrivate -> stringResource(R.string.kept_private_tab)
        page.url.isEmpty() -> stringResource(R.string.kept_new_page)
        else -> PageTitle.headline(page.title, page.url)
    }
    val closeLabel = stringResource(R.string.kept_close_page)
    // The same words the deck's card says for the page on screen.
    val currentLabel = stringResource(R.string.kept_current_page)
    val corner = GridCardCorner
    val shape = remember(corner) { RoundedCornerShape(corner) }
    // A picture dropped while the page was off screen comes back from disk,
    // and a card scrolled out of the grid lets go of its own the way a card
    // far from the deck's focus does.
    LaunchedEffect(page.id) { session?.let(pages::loadShot) }
    DisposableEffect(page.id) {
        onDispose {
            gridFrames.cells.remove(page.id)
            session?.let(pages::dropShot)
        }
    }
    // A swipe to the right throws the card away, the way Safari's tab grid
    // closes a tab with a swipe; iOS does the same. Left stays still: on iOS
    // it is the spaces drawer's pull, and the two grids move alike.
    val scope = rememberCoroutineScope()
    val swipe = remember(page.id) { DragValue(0f, min = 0f) }
    var thrown by remember(page.id) { mutableStateOf(false) }
    val currentOnClose by rememberUpdatedState(onClose)
    val screenWidth = LocalView.current.width.toFloat().coerceAtLeast(1f)

    Column(
        modifier
            .fillMaxWidth()
            // Outside the layer that moves the card, so the finger is read
            // where the cell stands and its speed is the finger's own. Keyed
            // on the width too, so a turned phone throws the card far enough.
            .pointerInput(page.id, screenWidth) {
                val tracker = VelocityTracker()
                fun settle() {
                    val velocity = tracker.calculateVelocity().x
                    val distance = swipe.value
                    val flicked = distance > 30.dp.toPx() && velocity > 1200f
                    if (distance > screenWidth * 0.3f || flicked) {
                        thrown = true
                        scope.launch {
                            swipe.animateTo(screenWidth, tween(200), initialVelocity = velocity)
                            currentOnClose()
                        }
                    } else {
                        scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.8f), velocity) }
                    }
                }
                detectHorizontalDragGestures(
                    onDragStart = { tracker.resetTracking() },
                    onDragEnd = { if (!thrown) settle() },
                    onDragCancel = {
                        if (!thrown) scope.launch { swipe.animateTo(0f, spring(dampingRatio = 0.8f)) }
                    },
                ) { change, delta ->
                    if (thrown) return@detectHorizontalDragGestures
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    swipe.snap(swipe.value + delta)
                }
            }
            .graphicsLayer {
                translationX = swipe.value
                this.alpha = alpha() * (1f - min(0.7f, swipe.value / screenWidth))
            },
    ) {
        // The menu sits outside the clipped picture, as it does on a deck card.
        Box(Modifier.fillMaxWidth()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    // Portrait, as the page itself is on a phone.
                    .aspectRatio(0.75f)
                    // The browser flies the page into this picture and grows
                    // it back out of it, so it has to know where it is.
                    .onGloballyPositioned { gridFrames.cells[page.id] = it }
                    // The page itself stands in for the picture on its way.
                    .graphicsLayer { if (hidesPicture) this.alpha = 0f }
                    .clip(shape)
                    .background(surface)
                    .combinedClickable(onClick = onOpen, onLongClick = onMenuOpen)
                    // The card and its close button read as one node, as on a
                    // deck card, so the close action rides along as a custom
                    // one for TalkBack.
                    .semantics {
                        contentDescription = if (isCurrent) "$title, $currentLabel" else title
                        customActions = listOf(
                            CustomAccessibilityAction(closeLabel) {
                                onClose()
                                true
                            },
                        )
                    },
            ) {
                if (page.isPrivate) {
                    PrivatePageCover()
                } else {
                    // A cell is not a page's shape: the page fills its width
                    // from the top and the cell shows the top of it, the rest
                    // cut off, as Safari's tab grid does.
                    OpenPageShot(
                        page = page,
                        session = session,
                        surface = surface,
                        contentScale = ContentScale.Crop,
                    )
                }
                if (isCurrent) {
                    Box(Modifier.fillMaxSize().border(2.dp, zen.ink.copy(alpha = 0.7f), shape))
                }
                // A hairline on the card's edge, as the deck's cards carry: a
                // white page on the pale fog would otherwise read as running
                // past the rounded shape it is clipped to.
                Box(
                    Modifier
                        .fillMaxSize()
                        .border(0.5.dp, zen.ink.copy(alpha = 0.08f), shape),
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        // 48 dp of touch around the circle, which itself
                        // keeps the size the card draws it at.
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = closeLabel,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            PageCardMenu(
                expanded = menuOpen,
                page = page,
                spaces = spaces,
                canPin = canPin,
                pinsIntoFolders = pinsIntoFolders,
                onDismiss = onMenuDismiss,
                onPin = { destination ->
                    onMenuDismiss()
                    onPin(destination)
                },
                onShare = {
                    onMenuDismiss()
                    onShare()
                },
                onBookmark = {
                    onMenuDismiss()
                    onBookmark()
                },
                onSendToDevice = onSendToDevice?.let { send ->
                    {
                        onMenuDismiss()
                        send()
                    }
                },
                onClose = onClose,
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (page.isPrivate) {
                Icon(
                    painter = painterResource(R.drawable.ic_incognito),
                    contentDescription = null,
                    tint = zen.ink,
                    modifier = Modifier.size(16.dp),
                )
            } else if (page.url.isNotEmpty()) {
                Favicon(urlString = page.url, size = 16.dp)
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = zen.ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One page: the whole screen in small, its icon and name above it. */
@Composable
private fun OpenPageCard(
    page: OpenPage,
    pages: BrowserPages,
    isCurrent: Boolean,
    hidesPicture: Boolean,
    /** Growing to the whole screen: it casts nothing. */
    isExpanding: Boolean,
    expansion: () -> Float,
    /** Nothing lies on top of this card, so its name has the whole width. */
    isFrontCard: Boolean,
    width: Dp,
    height: Dp,
    offset: () -> Float,
    reveal: () -> Float,
    menuOpen: Boolean,
    onMenuOpen: () -> Unit,
    onMenuDismiss: () -> Unit,
    onOpen: () -> Unit,
    spaces: List<ZenSpaces.ZenSpace>,
    /** Signed in and with spaces, the menu offers "Pin to space". */
    canPin: Boolean,
    pinsIntoFolders: Boolean,
    onClose: () -> Unit,
    onPin: (PinDestination) -> Unit,
    onShare: () -> Unit,
    onBookmark: () -> Unit,
    /** Null when the page cannot be sent: signed out, private, not a web page. */
    onSendToDevice: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    val title = when {
        // A private page keeps its site to itself: one name for all of them.
        page.isPrivate -> stringResource(R.string.kept_private_tab)
        page.url.isEmpty() -> stringResource(R.string.kept_new_page)
        else -> PageTitle.headline(page.title, page.url)
    }
    val currentLabel = stringResource(R.string.kept_current_page)
    val closeLabel = stringResource(R.string.kept_close_page)
    val session = remember(page.id) { pages.session(page.id) }
    val cornerPx = rememberDeckCardCornerPx()
    val shape = remember(cornerPx) { RoundedCornerShape(cornerPx) }
    val surface = MaterialTheme.colorScheme.surface
    val iconSide = 22.dp
    val headerInset = 20.dp
    val iconGap = 8.dp

    // Only the cards near the focus hold a picture. Derived, so the card does
    // not recompose with every frame of a swipe, only as it crosses the edge.
    val currentOffset by rememberUpdatedState(offset)
    val near by remember {
        derivedStateOf { currentOffset().let { it > -PICTURE_CARDS_BEHIND && it < PICTURE_CARDS_AHEAD } }
    }
    LaunchedEffect(page.id, near) {
        session?.let { if (near) pages.loadShot(it) else pages.dropShot(it) }
    }

    Box(modifier.requiredSize(width, height)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (hidesPicture) 0f else 1f }
                .shadow(
                    elevation = if (isExpanding) 0.dp else 7.dp,
                    shape = shape,
                    clip = false,
                    ambientColor = Color.Black.copy(alpha = 0.3f),
                    spotColor = Color.Black.copy(alpha = 0.3f),
                )
                .graphicsLayer {
                    // Grown to the page, its bottom edge meets the bar's plate
                    // and its top edge the status bar's strip. The top squares
                    // off only over the last stretch: until then it is a card.
                    val grown = if (isExpanding) expansion() else 0f
                    val bottom = cornerPx * (1f - grown)
                    val late = ((grown - 0.7f) / 0.3f).coerceIn(0f, 1f)
                    val top = cornerPx * (1f - late * late * (3f - 2f * late))
                    this.shape = RoundedCornerShape(top, top, bottom, bottom)
                    clip = true
                }
                // The deck's gestures sit on its parent; TalkBack needs them here.
                .semantics {
                    contentDescription = if (isCurrent) "$title, $currentLabel" else title
                    onClick {
                        onOpen()
                        true
                    }
                    onLongClick {
                        onMenuOpen()
                        true
                    }
                    customActions = listOf(
                        CustomAccessibilityAction(closeLabel) {
                            onClose()
                            true
                        },
                    )
                },
        ) {
            if (page.isPrivate) {
                PrivatePageCover()
            } else {
                OpenPageShot(page = page, session = session, surface = surface)
            }
            // Cards the deck is not resting on sit a little in the dark, the
            // ones behind more than the one lying on top. On a dark background
            // the shadows hardly show, so the dimming does more of the work.
            val dark = zen.isDark
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        val away = offset()
                        val dim = if (dark) {
                            if (away < 0f) min(0.45f, -away * 0.3f) else min(0.26f, away * 0.22f)
                        } else {
                            if (away < 0f) min(0.3f, -away * 0.2f) else min(0.16f, away * 0.14f)
                        }
                        drawRect(Color.Black, alpha = dim)
                    },
            )
            // Dark: a faint light rim draws each card's edge over the one below.
            if (dark && !isExpanding) {
                Box(Modifier.fillMaxSize().border(0.75.dp, Color.White.copy(alpha = 0.14f), shape))
            }
        }
        Row(
            modifier = Modifier
                .wrapContentSize(unbounded = true, align = Alignment.TopStart)
                .offset(x = headerInset, y = -(iconSide + iconGap))
                .graphicsLayer {
                    alpha = reveal() * (1f - (max(0f, -offset() - 1.5f) * 2f).coerceAtMost(1f))
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(iconGap),
        ) {
            if (page.isPrivate) {
                Icon(
                    painter = painterResource(R.drawable.ic_incognito),
                    contentDescription = null,
                    tint = zen.ink,
                    modifier = Modifier.size(iconSide),
                )
            } else if (page.url.isNotEmpty()) {
                Favicon(urlString = page.url, size = iconSide)
            } else {
                Spacer(Modifier.size(iconSide))
            }
            val room = if (isFrontCard) width - headerInset * 2 else width * 0.727f - 12.dp
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = zen.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = (room - iconSide - iconGap).coerceAtLeast(0.dp))
                    .graphicsLayer {
                        alpha = 1f - (abs(offset()) * 2.5f).coerceAtMost(1f)
                    },
            )
        }
        PageCardMenu(
            expanded = menuOpen,
            page = page,
            spaces = spaces,
            canPin = canPin,
            pinsIntoFolders = pinsIntoFolders,
            onDismiss = onMenuDismiss,
            onPin = { destination ->
                onMenuDismiss()
                onPin(destination)
            },
            onShare = {
                onMenuDismiss()
                onShare()
            },
            onBookmark = {
                onMenuDismiss()
                onBookmark()
            },
            onSendToDevice = onSendToDevice?.let { send ->
                {
                    onMenuDismiss()
                    send()
                }
            },
            onClose = onClose,
        )
    }
}

/**
 * A private page in the overview, and on its way there: no picture of the
 * site, only the private page's dark surface, its eyes and its name, in the
 * system's own white.
 */
@Composable
internal fun PrivatePageCover(
    modifier: Modifier = Modifier,
    /** Around the part a card shows: the flying page centers its eyes where the card will. */
    contentPadding: PaddingValues = PaddingValues(),
    /** A locked page: the button below the name that brings up the prompt. */
    onUnlock: (() -> Unit)? = null,
) {
    // Laid out at a card's size and only scaled to the size it is shown at, so
    // the name does not shift as the card takes over from the flying page.
    BoxWithConstraints(
        modifier.fillMaxSize().background(PrivatePageDark).padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        val factor = maxWidth / PrivateCoverCardWidth
        Column(
            modifier = Modifier.graphicsLayer {
                scaleX = factor
                scaleY = factor
            },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_incognito),
                contentDescription = null,
                tint = PrivateInk,
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.browser_incognito),
                style = MaterialTheme.typography.titleMedium,
                color = PrivateInk,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (onUnlock != null) {
            // Below the eyes and name, which keep the card's place.
            TextButton(
                onClick = onUnlock,
                modifier = Modifier.offset(y = 39.dp * factor + 40.dp),
                colors = ButtonDefaults.textButtonColors(
                    containerColor = Color.White.copy(alpha = 0.14f),
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    text = stringResource(R.string.private_lock_unlock),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

/** A focused card's width on a phone, where the cover's sizes are drawn at. */
private val PrivateCoverCardWidth = 276.dp

/**
 * The page as it looked when it was last on screen, on its own color; its
 * favicon until then. Only the page: the status bar's strip is not part of a card.
 */
@Composable
private fun OpenPageShot(
    page: OpenPage,
    session: PageSession?,
    surface: Color,
    /**
     * How the picture sits in the box it is given. A deck card is the page's
     * shape, so the page fills its width and nothing is cut. A grid cell is
     * not: there the picture fills the cell from its top edge, showing the top
     * of the page and cutting the rest, as Safari's tab grid does.
     */
    contentScale: ContentScale = ContentScale.FillWidth,
) {
    val state = session?.viewModel?.state?.collectAsState()?.value
    val color = state?.siteThemeColor.takeIf { state?.pageError == null } ?: surface
    val shot = session?.shot
    Box(
        Modifier
            .fillMaxSize()
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        if (shot != null) {
            Image(
                bitmap = shot,
                contentDescription = null,
                contentScale = contentScale,
                alignment = Alignment.TopCenter,
                modifier = Modifier.fillMaxSize(),
            )
        } else if (page.url.isNotEmpty()) {
            Favicon(urlString = page.url, size = 36.dp)
        }
    }
}

private enum class CardMenuRow { PIN, BOOKMARK, SHARE, SEND }

/** The card's "Send to Device", where the page menu would offer it too. */
private fun sendToDevice(page: OpenPage, signedIn: Boolean, send: () -> Unit): (() -> Unit)? =
    send.takeIf {
        SendToDeviceMenu.isVisible(signedIn = signedIn, isPrivate = page.privateProfile != null, url = page.url)
    }

/** Long press. Pin to space offers each space and, for a pin, its folders. */
@Composable
private fun PageCardMenu(
    expanded: Boolean,
    page: OpenPage,
    spaces: List<ZenSpaces.ZenSpace>,
    canPin: Boolean,
    pinsIntoFolders: Boolean,
    onDismiss: () -> Unit,
    onPin: (PinDestination) -> Unit,
    onShare: () -> Unit,
    onBookmark: () -> Unit,
    onSendToDevice: (() -> Unit)?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val lock by PrivateTabLock.state.collectAsState()
    // A locked private card keeps its page under the cover: no sheet for it.
    // (A popup's lock is its opener's; asking by the page's own id errs on hiding.)
    val locked = page.privateProfile != null && lock.isLocked(page.id)
    // Read once per opening: the switches live in the preferences.
    val showsBookmark = remember(expanded, page.url) {
        expanded && SendToDeviceMenu.isWebAddress(page.url) &&
            BookmarksSaving.effectiveSources(context).isNotEmpty()
    } && !locked
    var pinning by remember(expanded) { mutableStateOf(false) }
    ZenMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (pinning) {
            // One card per space: the space first, then its folders. The
            // indent sits in the label, so every row's highlight spans the card.
            spaces.forEachIndexed { spaceIndex, space ->
                val folders = if (pinsIntoFolders) PinDestinationModel.folderEntries(space) else emptyList()
                if (spaceIndex > 0) ZenMenuGroupGap()
                ZenMenuGroup(index = spaceIndex, count = spaces.size) {
                    ZenMenuItem(
                        text = { Text(space.name.ifEmpty { stringResource(R.string.share_workspace) }) },
                        onClick = { onPin(PinDestination(spaceId = space.id)) },
                        index = 0,
                        count = folders.size + 1,
                        leadingIcon = space.icon?.takeIf { it.isNotEmpty() }?.let { icon ->
                            { ZenIconView(icon = icon, size = 18.dp) }
                        },
                    )
                    folders.forEachIndexed { index, folder ->
                        ZenMenuItem(
                            text = {
                                Text(
                                    text = "\u2003".repeat(folder.depth) +
                                        folder.name.ifEmpty { stringResource(R.string.tabs_folder) },
                                )
                            },
                            onClick = {
                                onPin(PinDestination(spaceId = space.id, folderId = folder.folderId))
                            },
                            index = index + 1,
                            count = folders.size + 1,
                            leadingIcon = {
                                Image(
                                    painter = painterResource(R.drawable.ic_folder),
                                    contentDescription = null,
                                    colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurface),
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                    }
                }
            }
            return@ZenMenu
        }
        val hasUrl = page.url.isNotEmpty()
        val showsPin = hasUrl && canPin
        // Pin, Bookmark, Share, Send to Device: each only where it can act.
        val rows = buildList {
            if (showsPin) add(CardMenuRow.PIN)
            if (hasUrl && showsBookmark) add(CardMenuRow.BOOKMARK)
            if (hasUrl) add(CardMenuRow.SHARE)
            if (hasUrl && onSendToDevice != null) add(CardMenuRow.SEND)
        }
        if (rows.isNotEmpty()) {
            ZenMenuGroup(index = 0, count = 2) {
                rows.forEachIndexed { index, row ->
                    when (row) {
                        CardMenuRow.PIN -> ZenMenuItem(
                            // Folders only for a pin: otherwise the save lands as a normal tab.
                            text = {
                                Text(
                                    stringResource(
                                        if (pinsIntoFolders) R.string.kept_pin_to_space else R.string.kept_save_to_space,
                                    ),
                                )
                            },
                            onClick = { pinning = true },
                            index = index,
                            count = rows.size,
                            enabled = spaces.isNotEmpty(),
                            leadingIcon = { Icon(Icons.Outlined.PushPin, contentDescription = null) },
                            trailingContent = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                )
                            },
                        )
                        CardMenuRow.BOOKMARK -> ZenMenuItem(
                            text = { Text(stringResource(R.string.bookmark_add_to)) },
                            onClick = onBookmark,
                            index = index,
                            count = rows.size,
                            leadingIcon = { Icon(Icons.Outlined.BookmarkBorder, contentDescription = null) },
                        )
                        CardMenuRow.SHARE -> ZenMenuItem(
                            text = { Text(stringResource(R.string.browser_share)) },
                            onClick = onShare,
                            index = index,
                            count = rows.size,
                            leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null) },
                        )
                        CardMenuRow.SEND -> ZenMenuItem(
                            text = { Text(stringResource(R.string.send_tab_title)) },
                            onClick = { onSendToDevice?.invoke() },
                            index = index,
                            count = rows.size,
                            leadingIcon = { Icon(Icons.Outlined.Devices, contentDescription = null) },
                        )
                    }
                }
            }
            ZenMenuGroupGap()
        }
        ZenMenuGroup(index = 1, count = 2) {
            ZenMenuItem(
                text = {
                    Text(
                        stringResource(R.string.kept_close_page),
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                onClick = onClose,
                index = 0,
                count = 1,
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                colors = zenMenuItemColors(
                    textColor = MaterialTheme.colorScheme.error,
                    iconColor = MaterialTheme.colorScheme.error,
                ),
            )
        }
    }
}

/**
 * Long press on a link with link previews off: the link's own actions in a
 * dialog, the plain menu the preview card stands in for. An image the link
 * wraps adds its own actions under the link's, in the same dialog.
 */
@Composable
internal fun LinkMenu(
    menu: BrowserHitMenu,
    /** Another app claims the link, so the menu offers it. */
    canOpenInApp: Boolean,
    onOpenInApp: () -> Unit,
    onOpenInNewPage: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
    /** What following the link is called here: a new page, or the same one. */
    @StringRes openLabelRes: Int = R.string.browser_open_in_new_tab,
    /** The image under the finger: its actions come below the link's. */
    saveImage: Boolean = menu.canSaveImage,
    onSaveImage: () -> Unit = {},
    onOpenImageInNewPage: () -> Unit = {},
    onCopyImage: () -> Unit = {},
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(menu.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                val linkActionCount = if (canOpenInApp) 3 else 2
                var linkActionIndex = 0
                ZenMenuGroup(index = 0, count = if (menu.hasImageActions) 2 else 1) {
                    ZenMenuItem(
                        text = { Text(stringResource(openLabelRes)) },
                        onClick = onOpenInNewPage,
                        index = linkActionIndex++,
                        count = linkActionCount,
                    )
                    // The app that claims the link, right below the browser's
                    // own page: the reader picked this menu on purpose.
                    if (canOpenInApp) {
                        ZenMenuItem(
                            text = { Text(stringResource(R.string.browser_open_in_app)) },
                            onClick = onOpenInApp,
                            index = linkActionIndex++,
                            count = linkActionCount,
                        )
                    }
                    ZenMenuItem(
                        text = { Text(stringResource(R.string.browser_share)) },
                        onClick = onShare,
                        index = linkActionIndex++,
                        count = linkActionCount,
                    )
                }
                if (menu.hasImageActions) {
                    ZenMenuGroupGap()
                    ImageActionRows(
                        menu = menu,
                        saveImage = saveImage,
                        onSaveImage = onSaveImage,
                        onOpenImageInNewPage = onOpenImageInNewPage,
                        onCopyImage = onCopyImage,
                        groupIndex = 1,
                        groupCount = 2,
                    )
                }
            }
        },
        confirmButton = {},
    )
}

/**
 * Long press on an image in a page, with no link around it: its own actions in
 * a dialog. A link peeks in the floating card instead.
 */
@Composable
internal fun ImageMenu(
    menu: BrowserHitMenu,
    onSaveImage: () -> Unit,
    onOpenImageInNewPage: () -> Unit,
    onCopyImage: () -> Unit,
    onDismiss: () -> Unit,
    /** A preview has no browser downloads behind it: it offers no Save. */
    saveImage: Boolean = menu.canSaveImage,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(menu.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                ImageActionRows(
                    menu = menu,
                    saveImage = saveImage,
                    onSaveImage = onSaveImage,
                    onOpenImageInNewPage = onOpenImageInNewPage,
                    onCopyImage = onCopyImage,
                    groupIndex = 0,
                    groupCount = 1,
                )
            }
        },
        confirmButton = {},
    )
}

/** The image's rows: save, open and copy, each only where it can act. */
@Composable
private fun ImageActionRows(
    menu: BrowserHitMenu,
    saveImage: Boolean,
    onSaveImage: () -> Unit,
    onOpenImageInNewPage: () -> Unit,
    onCopyImage: () -> Unit,
    /** Where this group sits among the dialog's groups. */
    groupIndex: Int,
    groupCount: Int,
) {
    val imageActions = buildList {
        if (saveImage) add(R.string.browser_image_save to onSaveImage)
        if (menu.canOpenImage) add(R.string.browser_image_open to onOpenImageInNewPage)
        if (menu.canCopyImage) add(R.string.browser_image_copy to onCopyImage)
    }
    ZenMenuGroup(index = groupIndex, count = groupCount) {
        imageActions.forEachIndexed { index, (label, action) ->
            ZenMenuItem(
                text = { Text(stringResource(label)) },
                onClick = action,
                index = index,
                count = imageActions.size,
            )
        }
    }
}

internal fun copyLink(context: Context, url: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("URL", url))
    Haptics.perform(context, Haptics.Kind.SELECTION)
}
