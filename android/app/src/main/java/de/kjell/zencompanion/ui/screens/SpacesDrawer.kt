package de.kjell.zencompanion.ui.screens

import android.os.Build
import android.view.RoundedCorner
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.ui.motion.DragValue
import de.kjell.zencompanion.ui.motion.rememberReducedMotion
import de.kjell.zencompanion.ui.motion.springStiffness
import de.kjell.zencompanion.util.Haptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

// The browser is the app's screen; the spaces lie behind it on the right.
// Opening the spaces slides the browser to the left as a card, darker the
// further it goes, until a strip of it stays at the start edge. Mirrors
// iOS `SpacesDrawer.swift`.
//
// The spaces open only from the open pages' overview: from the grip on its
// right edge, or by swiping on past its last card. They close with a tap or a
// drag on the strip of browser that stays, by swiping right on the first
// space, or with the system back gesture.
//
// With "Show spaces full screen" on, the card leaves the screen whole and a
// grip on the spaces' start edge takes the strip's place as the way back.

/**
 * The drawer's motion as plain numbers, so it can be tested without a view.
 *
 * Positions are a fraction of the travel: 0 is closed (the browser covers the
 * screen), 1 is open. Translations and velocities are in pixels and pixels
 * per second, positive toward open.
 */
object DrawerMotion {
    /** Share of the width the browser moves aside. */
    const val WidthShare = 0.88f
    /** On a wide screen the spaces do not need more than this. */
    val MaxTravel: Dp = 560.dp
    /** A flick at least this fast decides the direction on its own. */
    val FlickVelocity: Dp = 400.dp
    /** A slow release changes state once the drawer is this far along. */
    const val CommitFraction = 0.35f
    /** How dark the card gets once open (Lens: about half as bright). */
    const val MaxDim = 0.47f
    /**
     * Overscroll past the space nearest the browser strip that closes the
     * drawer when the finger lifts, even without a flick.
     */
    val OverscrollClose: Dp = 60.dp

    /** How far the browser moves aside on a screen this wide. */
    fun travel(widthPx: Float, maxTravelPx: Float, fullScreen: Boolean = false): Float =
        if (fullScreen) {
            // Full screen: the card leaves the screen whole, cap or not.
            widthPx.coerceAtLeast(0f)
        } else {
            minOf(widthPx * WidthShare, maxTravelPx).coerceAtLeast(0f)
        }

    /**
     * Whether a drag released past the last space closes the drawer: dragged
     * [closeDistancePx] past the end, or flicked toward the browser.
     * [closingVelocityPx] is positive toward closed.
     */
    fun closesFromOverscroll(
        overscrollPx: Float,
        closeDistancePx: Float,
        closingVelocityPx: Float,
        flickVelocityPx: Float,
    ): Boolean = overscrollPx >= closeDistancePx || closingVelocityPx >= flickVelocityPx

    /** Where the drawer stands with the finger this far from where it rested. */
    fun progress(restingOpen: Boolean, translationPx: Float, travelPx: Float): Float {
        if (travelPx <= 0f) return if (restingOpen) 1f else 0f
        val start = if (restingOpen) 1f else 0f
        return (start + translationPx / travelPx).coerceIn(0f, 1f)
    }

    /** Whether the drawer comes to rest open once the finger lets go. */
    fun settlesOpen(restingOpen: Boolean, progress: Float, velocityPx: Float, flickVelocityPx: Float): Boolean {
        if (abs(velocityPx) >= flickVelocityPx) return velocityPx > 0f
        return if (restingOpen) progress > 1f - CommitFraction else progress > CommitFraction
    }

    /**
     * The finger's speed as the animation's starting speed, in travels per
     * second. Only speed toward the target carries over, and never so much
     * that the card shoots off in a jolt.
     */
    fun startVelocity(velocityPx: Float, travelPx: Float, towardOpen: Boolean): Float {
        if (travelPx <= 0f) return 0f
        val travels = velocityPx / travelPx
        return if (towardOpen) travels.coerceIn(0f, 8f) else travels.coerceIn(-8f, 0f)
    }
}

/**
 * The drawer's state. One per browser screen, shared through
 * [LocalSpacesDrawer] with the overview and the browser's chrome.
 */
@Stable
class SpacesDrawerState internal constructor(
    initiallyOpen: Boolean,
    private val scope: CoroutineScope,
    private val onStateChange: () -> Unit,
    /** A light tick as a drag passes the point where letting go changes sides. */
    private val onCrossing: () -> Unit = {},
) {
    /** Where a release would take the drawer right now, while a finger moves it. */
    private var releaseOpens: Boolean? = null

    /**
     * Where the drawer stands, 0 closed to 1 open. A finger writes it in the
     * event that carried the movement ([DragValue.snap]), so the card is where
     * the finger is on the next frame. Bounded: a fast flick close to the
     * target would swing a critically damped spring past it once; at a bound
     * the glide ends on the target.
     */
    private val position = DragValue(if (initiallyOpen) 1f else 0f, min = 0f, max = 1f)

    /** Where the drawer rests: open shows the spaces. */
    var isOpen by mutableStateOf(initiallyOpen)
        private set

    /** A finger (or the back gesture) moves it. */
    var isTracking by mutableStateOf(false)
        private set

    /**
     * Goes up by one each time a page opens from the spaces: the browser
     * leaves its overview for that page while the drawer closes over it.
     */
    var pageRequests by mutableIntStateOf(0)
        private set

    /**
     * Where it stands right now, 0 closed to 1 open. Read it in draw or
     * layer lambdas (graphicsLayer, drawWithContent), not in composition,
     * so a swipe recomposes nothing.
     */
    val progress: Float get() = position.value

    /** Pixels for the whole way; the host keeps it in line with its layout. */
    var travelPx: Float = 1f
    /** A flick at least this fast (px/s) decides the direction. */
    var flickVelocityPx: Float = 1000f
    /** Reduced motion: a short ease instead of the spring. */
    var reduceMotion: Boolean = false

    /** The finger is [translationPx] from where the drawer rested, positive toward open. */
    fun track(translationPx: Float) {
        if (!isTracking) releaseOpens = isOpen
        isTracking = true
        val target = DrawerMotion.progress(isOpen, translationPx, travelPx)
        val opens = DrawerMotion.settlesOpen(isOpen, target, 0f, flickVelocityPx)
        if (opens != releaseOpens) {
            releaseOpens = opens
            onCrossing()
        }
        // The finger's position, in this frame: no coroutine between the two.
        position.snap(target)
    }

    /** The finger lets go with [velocityPx] (px/s, positive toward open). */
    fun endTracking(velocityPx: Float) {
        if (!isTracking) return
        val open = DrawerMotion.settlesOpen(isOpen, progress, velocityPx, flickVelocityPx)
        settle(open, velocityPx)
    }

    fun open() = settle(open = true)
    fun close() = settle(open = false)

    /** A page opened from the spaces: the browser shows it, and the drawer closes over the change. */
    fun showRequestedPage() {
        pageRequests += 1
        close()
    }

    private fun settle(open: Boolean, velocityPx: Float = 0f) {
        if (open != isOpen) onStateChange()
        isOpen = open
        isTracking = false
        releaseOpens = null
        val target = if (open) 1f else 0f
        scope.launch {
            if (reduceMotion) {
                position.animateTo(target, tween(200, easing = FastOutSlowInEasing))
            } else {
                // Like Lens: a soft glide of about half a second, no overshoot,
                // starting at the finger's own speed.
                position.animateTo(
                    target,
                    spring(dampingRatio = 1f, stiffness = springStiffness(0.5), visibilityThreshold = 0.0005f),
                    initialVelocity = DrawerMotion.startVelocity(velocityPx, travelPx, towardOpen = open),
                )
            }
        }
    }
}

/** The drawer the browser sits on, if any. */
val LocalSpacesDrawer = staticCompositionLocalOf<SpacesDrawerState?> { null }

/**
 * The system took the touch away instead of the finger lifting. Compose hands
 * an Android `ACTION_CANCEL` on as an up whose [PointerEvent.motionEvent] is
 * null — the back gesture's edge does that a few pixels into a drag. Read as a
 * tap, it closed the spaces under the finger, and the back that followed then
 * had no handler and took the activity with it.
 */
internal fun PointerEvent.isSystemCancel(): Boolean =
    motionEvent == null && changes.all { !it.pressed }

@Composable
fun rememberSpacesDrawerState(initiallyOpen: Boolean): SpacesDrawerState {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val reduced = rememberReducedMotion()
    // The resting state outlives a configuration change; the animation does not need to.
    var savedOpen by rememberSaveable { mutableStateOf(initiallyOpen) }
    val state = remember {
        SpacesDrawerState(
            initiallyOpen = savedOpen,
            scope = scope,
            onStateChange = { Haptics.perform(context, Haptics.Kind.CONFIRM) },
            onCrossing = { Haptics.perform(context, Haptics.Kind.SELECTION) },
        )
    }
    savedOpen = state.isOpen
    state.flickVelocityPx = with(density) { DrawerMotion.FlickVelocity.toPx() }
    state.reduceMotion = reduced
    return state
}

/** The display's corner radius, so the card's corners match the screen's. */
@Composable
fun rememberDisplayCornerRadius(): Dp {
    val view = LocalView.current
    val density = LocalDensity.current
    return remember(view) {
        val px = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            view.rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius
        } else {
            null
        }
        if (px != null && px > 0) with(density) { px.toDp() } else 28.dp
    }
}

// MARK: - Layers

/**
 * The spaces behind the browser: they draw only while they can be seen, and
 * accessibility reaches them only once the drawer is open.
 */
fun Modifier.drawerBackLayer(drawer: SpacesDrawerState): Modifier =
    this
        .graphicsLayer { alpha = if (drawer.progress > 0f) 1f else 0f }
        .then(if (drawer.isOpen) Modifier else Modifier.clearAndSetSemantics { })

/**
 * The browser as a card: moved aside by the drawer, rounded like the display
 * once it moves, with a soft shadow on its edge and darker the further it
 * goes. Everything is read in layer and draw lambdas, so a swipe only redraws.
 */
fun Modifier.drawerCard(drawer: SpacesDrawerState, cornerRadius: Dp): Modifier =
    this
        .then(if (drawer.isOpen) Modifier.clearAndSetSemantics { } else Modifier)
        .graphicsLayer {
            val progress = drawer.progress
            val moving = progress > 0.001f
            translationX = -drawer.travelPx * progress
            shape = if (moving) RoundedCornerShape(cornerRadius) else RectangleShape
            clip = moving
            shadowElevation = if (moving) 18.dp.toPx() else 0f
        }
        .drawWithContent {
            drawContent()
            val dim = DrawerMotion.MaxDim * drawer.progress
            if (dim > 0f) drawRect(Color.Black.copy(alpha = dim))
        }

/**
 * Lies over the strip of browser card that stays while the spaces are open:
 * a tap or a drag to the right brings the browser back.
 *
 * It covers the strip and nothing else. A finger on the spaces beside it
 * belongs to the spaces: an overlay wide enough to sit over their first
 * thirty points takes the whole gesture at hit-test time, so a drag to the
 * left that starts there turns no page — and closes nothing either. Read
 * from the spaces instead, a drag to the right on the first space still
 * brings the browser back with the finger, because the pager's overscroll
 * feeds the drawer (`rememberDrawerClosePan`), exactly as iOS's close pan
 * takes the overflow of the spaces' own scroll view.
 *
 * One pointer handler sees the whole surface, so a tap and a drag can never
 * race for the same finger. Place it in the host as a sibling above the card,
 * not inside it: the card moves, this does not, so the finger is read on the
 * screen.
 */
@Composable
fun DrawerReturnStrip(
    drawer: SpacesDrawerState,
    stripWidth: Dp,
    modifier: Modifier = Modifier,
) {
    if (!drawer.isOpen) return
    Box(
        modifier
            .fillMaxHeight()
            .width(stripWidth)
            // The strip lies on the system's back edge, where a drag to the
            // right is Android's back gesture. The lower 200 dp (the system's
            // limit per edge) are ours and follow the finger; above them the
            // back gesture closes the spaces instead of taking the activity
            // (the drawer's own BackHandler).
            .systemGestureExclusion()
            .pointerInput(drawer) {
                try {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val tracker = VelocityTracker()
                        // Past the slop the finger belongs to the close
                        // gesture, or to nothing: either way the tap is gone.
                        var claimed = false
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            // The system took the touch away (the back gesture's
                            // edge, a palm): not a tap, and no drag of ours.
                            if (event.isSystemCancel()) {
                                cancelled = true
                                break
                            }
                            if (change == null) {
                                cancelled = true
                                break
                            }
                            if (!change.pressed) break
                            val moved = change.position - down.position
                            if (!claimed) {
                                if (moved.getDistance() <= viewConfiguration.touchSlop) continue
                                // Only sideways: a vertical drag stays with
                                // whatever scrolls underneath.
                                if (abs(moved.x) <= abs(moved.y)) {
                                    cancelled = true
                                    break
                                }
                                claimed = true
                                tracker.addPosition(down.uptimeMillis, down.position)
                            }
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            // Back toward the browser is a drag to the right.
                            drawer.track(-(change.position.x - down.position.x).coerceAtLeast(0f))
                        }
                        if (claimed) {
                            drawer.endTracking(if (cancelled) 0f else -tracker.calculateVelocity().x)
                        } else if (!cancelled) {
                            drawer.close()
                        }
                    }
                } finally {
                    // A drag the system takes away (a second finger, a sheet,
                    // the screen turning) gets no end event: settle from
                    // where it was, as iOS's DrawerDragCancellation does.
                    if (drawer.isTracking) drawer.endTracking(0f)
                }
            }
            .semantics {
                contentDescription = "Back to browser"
                role = Role.Button
                onClick { drawer.close(); true }
            },
    )
}

/**
 * The grip on the start edge of the spaces when they fill the screen: the
 * browser card is out of sight there, so this is the way back. A tap closes
 * it, and a drag to the right brings the browser in with the drawer's own
 * motion. The mirror of [DrawerGrip], which lies on the overview's right edge.
 *
 * The grip itself never moves, so the finger is read in local coordinates.
 * A system bar or a cutout at the start edge keeps it clear. The system's own
 * back swipe owns that edge, so the grip asks for it back only where iOS has
 * the same edge gesture (the leading-edge swipe that closes the drawer); the
 * exclusion is the nail-sized grip, not the screen.
 */
@Composable
fun DrawerBackHandle(drawer: SpacesDrawerState, modifier: Modifier = Modifier) {
    if (!drawer.isOpen) return
    val layoutDirection = LocalLayoutDirection.current
    val startInset = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(layoutDirection)
    Box(
        modifier
            .padding(start = startInset)
            .size(width = 32.dp, height = 120.dp)
            // It shows with the spaces, under the last stretch of the finger.
            .graphicsLayer { alpha = ((drawer.progress - 0.5f) * 2f).coerceIn(0f, 1f) }
            .systemGestureExclusion()
            .pointerInput(drawer) {
                try {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val tracker = VelocityTracker()
                        var claimed = false
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            // The system took the touch away: not a tap.
                            if (event.isSystemCancel()) {
                                cancelled = true
                                break
                            }
                            if (change == null) {
                                cancelled = true
                                break
                            }
                            if (!change.pressed) break
                            val moved = change.position - down.position
                            if (!claimed) {
                                if (moved.getDistance() <= viewConfiguration.touchSlop) continue
                                // To the left is the pager's, and a vertical
                                // drag is not ours either: leave both alone.
                                if (moved.x <= 0f || abs(moved.x) <= abs(moved.y)) {
                                    cancelled = true
                                    break
                                }
                                claimed = true
                                tracker.addPosition(down.uptimeMillis, down.position)
                            }
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            // To the right is back toward the browser.
                            drawer.track(-(change.position.x - down.position.x).coerceAtLeast(0f))
                        }
                        if (claimed) {
                            drawer.endTracking(if (cancelled) 0f else -tracker.calculateVelocity().x)
                        } else if (!cancelled) {
                            drawer.close()
                        }
                    }
                } finally {
                    if (drawer.isTracking) drawer.endTracking(0f)
                }
            }
            .semantics {
                contentDescription = "Back to browser"
                role = Role.Button
                onClick { drawer.close(); true }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(start = 5.dp)
                .size(width = 6.dp, height = 56.dp)
                .shadow(2.dp, CircleShape)
                .background(Color.Black.copy(alpha = 0.38f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape),
        )
    }
}

/**
 * The grip on the right edge of the browser, on the open pages' overview and
 * on a page alike. Tap it, or drag it to the left: the browser follows the
 * finger as a card.
 *
 * The grip moves with the card, so the finger is read in root coordinates
 * (`localToRoot`), where the card's own movement does not show. One pointer
 * handler decides tap or drag on the slop, so the two can never both see the
 * same finger.
 *
 * It sits on Android's back edge: the small strip is excluded from the system
 * gesture so the drag reaches the drawer, and a leftward drag from the edge
 * never closes the page or turns into back. The strip stays well inside the
 * 200 dp the system allows per edge.
 */
@Composable
fun DrawerGrip(
    drawer: SpacesDrawerState,
    modifier: Modifier = Modifier,
    /** A page shows the same gesture without a handle drawn over its content. */
    showsHandle: Boolean = true,
    /** Taller than the handle, to catch a drag that starts anywhere on the edge. */
    height: Dp = 120.dp,
    width: Dp = 32.dp,
) {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        modifier
            .size(width = width, height = height)
            .onPlaced { coordinates = it }
            .graphicsLayer { alpha = (1f - drawer.progress * 2f).coerceIn(0f, 1f) }
            .systemGestureExclusion()
            .pointerInput(drawer) {
                fun rootX(position: Offset): Float =
                    coordinates?.localToRoot(position)?.x ?: position.x
                try {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (drawer.isOpen) return@awaitEachGesture
                        val startX = rootX(down.position)
                        val tracker = VelocityTracker()
                        var claimed = false
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            // The system took the touch away: not a tap that opens.
                            if (event.isSystemCancel()) {
                                cancelled = true
                                break
                            }
                            if (change == null) {
                                cancelled = true
                                break
                            }
                            if (!change.pressed) break
                            val moved = change.position - down.position
                            if (!claimed) {
                                if (moved.getDistance() <= viewConfiguration.touchSlop) continue
                                if (abs(moved.x) <= abs(moved.y)) {
                                    cancelled = true
                                    break
                                }
                                claimed = true
                                tracker.addPosition(down.uptimeMillis, Offset(startX, 0f))
                            }
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, Offset(rootX(change.position), 0f))
                            // To the left opens the drawer; the card follows
                            // the finger from the first pixel of travel.
                            drawer.track((startX - rootX(change.position)).coerceAtLeast(0f))
                        }
                        if (claimed) {
                            drawer.endTracking(if (cancelled) 0f else -tracker.calculateVelocity().x)
                        } else if (!cancelled) {
                            drawer.open()
                        }
                    }
                } finally {
                    if (drawer.isTracking) drawer.endTracking(0f)
                }
            }
            .semantics {
                contentDescription = "Show spaces"
                role = Role.Button
                onClick { drawer.open(); true }
            },
        contentAlignment = Alignment.CenterEnd,
    ) {
        if (showsHandle) {
            Box(
                Modifier
                    .padding(end = 5.dp)
                    .size(width = 6.dp, height = 56.dp)
                    .shadow(2.dp, CircleShape)
                    .background(Color.Black.copy(alpha = 0.38f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape),
            )
        }
    }
}
