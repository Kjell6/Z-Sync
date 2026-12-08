package de.kjell.zencompanion.ui.screens

import de.kjell.zencompanion.ui.theme.ZenLayout
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.components.EssentialsGrid
import de.kjell.zencompanion.ui.motion.DampingSwitchSelect
import de.kjell.zencompanion.ui.motion.StiffnessSwitchSelect
import de.kjell.zencompanion.ui.theme.zenColors
import de.kjell.zencompanion.util.Haptics
import kotlin.math.abs

/** Horizontal paging of `SpacePageContainer` — one page is full width. */
@Composable
internal fun SpacesPager(
    spaces: List<ZenSpaces.ZenSpace>,
    essentialsBySpace: Map<String, List<ZenSpaces.ZenTab>>,
    essentialsColumns: EssentialsColumns,
    selectedIndex: Int,
    /** One bookmarks page per effective source, before space 0 (Custom, then Zen). */
    bookmarkSources: List<BookmarksSource>,
    /** The bookmarks page showing (an index into [bookmarkSources]), or null for a space. */
    bookmarksPage: Int?,
    onSelect: (Int) -> Unit,
    onShowBookmarks: (Int) -> Unit,
    onDeleteTab: (String) -> Unit,
    onRenameTab: (String, String) -> Unit,
    onMoveTab: (String, String, String?) -> Unit,
    onPinTab: (String, String) -> Unit,
    onOpenUrl: (String, String?) -> Unit,
    /** Owned by `SpacesBrowserScreen`, which reads the live position for the background. */
    pagerState: PagerState,
    /** The same live swipe the background uses, so the tiles change with it. */
    swipe: State<SpaceSwipePosition>,
    /** System dark mode, the fallback for spaces without a theme of their own. */
    systemDark: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    // Keep the index and callback fresh inside the long-lived effect below:
    // it never restarts, so plain captures would read the FIRST composition's
    // values forever and compare against a stale index.
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentBookmarksPage by rememberUpdatedState(bookmarksPage)
    val bookmarkPageCount = bookmarkSources.size
    val currentBookmarkPageCount by rememberUpdatedState(bookmarkPageCount)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnShowBookmarks by rememberUpdatedState(onShowBookmarks)
    // Destination of a tap/restore scroll. While set, `settledPage` must not
    // write back: a jump of more than one space can briefly drop
    // `isScrollInProgress` (pre-jump or a no-op animation), which would
    // revert `selectedIndex`, cancel this effect, leave the pager on the old
    // page, and flash the destination theme over it.
    var programmaticTarget by remember { mutableStateOf<Int?>(null) }
    // The pager's own width, so a width change can line the pages up again.
    var pagerWidth by remember { mutableIntStateOf(0) }

    // Pager -> selection: report only the SETTLED page. `currentPage` also
    // changes while a scroll animation crosses an intermediate page (1 -> 3
    // passes 2); feeding that back rewrites `selectedIndex`, which cancels the
    // in-flight scroll below and freezes the pager half-way between two
    // spaces.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page ->
            val target = pagerPageFor(currentSelectedIndex, currentBookmarksPage, currentBookmarkPageCount)
            if (shouldApplySettledPage(page, target, programmaticTarget)) {
                when (val spaceIndex = pagerTarget(page, currentBookmarkPageCount)) {
                    null -> currentOnShowBookmarks(page)
                    else -> currentOnSelect(spaceIndex)
                }
            }
        }
    }
    // The tick comes when the switch is decided, not when it lands. A drag
    // flips `targetPage` the moment it crosses the page threshold; when only a
    // flick decides (a short drag that still settles on the next page), it
    // flips as the settle animation starts. Either way the finger has already
    // decided, so the tick precedes the animation, like a real pager. One tick
    // per scroll: the rest state resets the tick, so a multi-space jump or the
    // intermediate pages of a far scroll cannot tick twice, and a swipe that
    // never reaches another page never ticks at all. The first emission is the
    // page the pager opened on, so launch stays silent.
    LaunchedEffect(pagerState) {
        var anchor = pagerState.settledPage
        var ticked = false
        snapshotFlow {
            Triple(pagerState.settledPage, pagerState.targetPage, pagerState.isScrollInProgress)
        }.collect { (settled, target, scrolling) ->
            if (!scrolling) {
                anchor = settled
                ticked = false
            } else if (!ticked && target != anchor) {
                ticked = true
                Haptics.perform(context, Haptics.Kind.SELECTION)
            }
        }
    }
    // Selection -> pager: animate to external selections (dots, restore).
    LaunchedEffect(selectedIndex, bookmarksPage, bookmarkPageCount) {
        val target = pagerPageFor(selectedIndex, bookmarksPage, bookmarkPageCount)
        if (pagerState.pageCount == 0) return@LaunchedEffect
        val alreadyThere = pagerState.currentPage == target &&
            abs(pagerState.currentPageOffsetFraction) < 0.001f
        if (alreadyThere) {
            programmaticTarget = null
            return@LaunchedEffect
        }
        programmaticTarget = target
        try {
            pagerState.animateToSpace(target)
        } finally {
            if (programmaticTarget == target) programmaticTarget = null
        }
    }

    // A new width (a rotation, a fold, full-screen spaces coming on) puts every
    // page back through measure, and an offset measured against the old width
    // is a page out: iOS rebuilds the pager on a width change for exactly that
    // reason (`SpacesBrowserView`). The same reset here is an instant jump to
    // the space that is selected, so the pages line up with the new width
    // before anything is drawn, and a swipe in flight does not carry on with
    // the old page size.
    LaunchedEffect(pagerWidth) {
        if (pagerWidth <= 0 || pagerState.pageCount == 0) return@LaunchedEffect
        val page = pagerPageFor(selectedIndex, bookmarksPage, bookmarkPageCount)
            .coerceIn(0, pagerState.pageCount - 1)
        if (pagerState.currentPage != page || abs(pagerState.currentPageOffsetFraction) > 0.001f) {
            pagerState.scrollToPage(page)
        }
    }

    HorizontalPager(
        state = pagerState,
        beyondViewportPageCount = 1,
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { pagerWidth = it.width },
    ) { page ->
        val spaceIndex = pagerTarget(page, bookmarkPageCount)
        if (spaceIndex == null) {
            // A bookmarks page before the spaces, kept to the same centred
            // column as a space on a wide screen.
            val source = bookmarkSources.getOrNull(page) ?: return@HorizontalPager
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                Box(Modifier.widthIn(max = ZenLayout.MaxContentWidth).fillMaxHeight()) {
                    // Only the page on screen may take Back: while a space is
                    // showing, a folder left open here must not swallow it.
                    key(source) {
                        BookmarksPage(
                            source = source,
                            showsSourceInTitle = bookmarkPageCount > 1,
                            onOpenUrl = onOpenUrl,
                            isActive = page == pagerState.settledPage,
                        )
                    }
                }
            }
            return@HorizontalPager
        }
        val space = spaces[spaceIndex]
        val spaceEssentials = essentialsBySpace[space.id].orEmpty()
        val prevSpace = pagerTarget(page - 1, bookmarkPageCount)?.let(spaces::getOrNull)
        val nextSpace = pagerTarget(page + 1, bookmarkPageCount)?.let(spaces::getOrNull)
        val prevSharesEssentials = prevSpace != null &&
            essentialsGridsMatch(essentialsBySpace[prevSpace.id].orEmpty(), spaceEssentials)
        val nextSharesEssentials = nextSpace != null &&
            essentialsGridsMatch(essentialsBySpace[nextSpace.id].orEmpty(), spaceEssentials)
        // The page stays as wide as the pager, so a swipe pages from edge to
        // edge; its content keeps to the centred column on a wide screen.
        // The pinned essentials offset against the swipe, which moves the
        // whole page, so they measure the page and not the column.
        var pageWidthPx by remember { mutableStateOf(0f) }
        Box(
            Modifier.fillMaxSize().onSizeChanged { pageWidthPx = it.width.toFloat() },
            contentAlignment = Alignment.TopCenter,
        ) {
        Box(Modifier.widthIn(max = ZenLayout.MaxContentWidth).fillMaxHeight()) {
        SpacePageContainer(
            pageWidthPx = pageWidthPx,
            space = space,
            index = page,
            essentials = spaceEssentials,
            essentialsColumns = essentialsColumns,
            prevSharesEssentials = prevSharesEssentials,
            nextSharesEssentials = nextSharesEssentials,
            pagerState = pagerState,
            spaces = spaces,
            swipe = swipe,
            systemDark = systemDark,
            onDeleteTab = onDeleteTab,
            onRenameTab = onRenameTab,
            onMoveTab = { tabId, folderId -> onMoveTab(tabId, space.id, folderId) },
            onPinTab = { tabId -> onPinTab(tabId, space.id) },
            onOpenUrl = onOpenUrl,
        )
        }
        }
    }
}

/**
 * The two spaces a live pager position sits between, and how far into the
 * second one it has moved. [position] is `currentPage + currentPageOffsetFraction`
 * (Compose's offset fraction grows as the next page comes in), clamped here to
 * the page range.
 */
internal data class SpaceSwipePosition(val fromIndex: Int, val toIndex: Int, val fraction: Float)

internal fun spaceSwipePosition(position: Float, count: Int): SpaceSwipePosition {
    if (count <= 0) return SpaceSwipePosition(0, 0, 0f)
    val clamped = position.coerceIn(0f, (count - 1).toFloat())
    val from = clamped.toInt().coerceIn(0, count - 1)
    return SpaceSwipePosition(
        fromIndex = from,
        toIndex = (from + 1).coerceAtMost(count - 1),
        fraction = clamped - from,
    )
}

/**
 * The pager page for the current selection: the [bookmarkPages] bookmark
 * pages come first, so space `p` sits on page `p + bookmarkPages`.
 * `selectedIndex` keeps meaning "space index" everywhere else. A bookmarks
 * page that is no longer there falls back to the space.
 */
internal fun pagerPageFor(selectedIndex: Int, bookmarksPage: Int?, bookmarkPages: Int): Int =
    if (bookmarksPage != null && bookmarkPages > 0) {
        bookmarksPage.coerceIn(0, bookmarkPages - 1)
    } else {
        selectedIndex + bookmarkPages
    }

/** The space a pager page shows, or null for a bookmarks page. */
internal fun pagerTarget(page: Int, bookmarkPages: Int): Int? =
    if (page < bookmarkPages) null else page - bookmarkPages

/**
 * [spaceSwipePosition] over the pager's pages, in space terms: the bookmark
 * pages read as negative indices, so the backdrop and the essentials pick
 * the neutral app background (no theme) for them.
 */
internal fun spaceSwipePositionForPager(
    position: Float,
    spacesCount: Int,
    bookmarkPages: Int,
): SpaceSwipePosition {
    val pages = spaceSwipePosition(position, spacesCount + bookmarkPages)
    return SpaceSwipePosition(
        fromIndex = pages.fromIndex - bookmarkPages,
        toIndex = pages.toIndex - bookmarkPages,
        fraction = pages.fraction,
    )
}

/**
 * Essentials style for the swipe-blended backdrop. The background mixes the
 * two spaces' grounds evenly, so its luminance crosses halfway through the
 * page; the tiles follow that exact fraction. Spaces of the same polarity
 * never flip, however far the swipe goes.
 */
internal fun swipeEssentialsAreDark(fromDark: Boolean, toDark: Boolean, fraction: Float): Boolean =
    if (fromDark == toDark) fromDark else if (fraction < 0.5f) fromDark else toDark

/**
 * Two pages share one pinned essentials grid exactly when their effective tab
 * lists match — same-container spaces in container-specific mode, any two
 * spaces in shared mode.
 */
internal fun essentialsGridsMatch(
    a: List<ZenSpaces.ZenTab>,
    b: List<ZenSpaces.ZenTab>,
): Boolean = a.size == b.size && a.indices.all { a[it].id == b[it].id }

/**
 * During a tap/restore jump, ignore `settledPage` until the pager actually
 * lands on [programmaticTarget]. Otherwise a far-jump can settle on the
 * origin (or a pre-jump neighbor), overwrite the selection, and cancel the
 * animation — theme updates, pager does not.
 */
internal fun shouldApplySettledPage(
    settledPage: Int,
    selectedPage: Int,
    programmaticTarget: Int?,
): Boolean {
    if (programmaticTarget != null && settledPage != programmaticTarget) return false
    return settledPage != selectedPage
}

private suspend fun PagerState.animateToSpace(page: Int) {
    val spec = spring<Float>(
        dampingRatio = DampingSwitchSelect,
        stiffness = StiffnessSwitchSelect,
    )
    val size = layoutInfo.pageSize + layoutInfo.pageSpacing
    if (size > 0) {
        // Pixel delta so a skip of 2+ spaces is one continuous spring. The
        // built-in `animateScrollToPage` pre-jumps and can consume 0 px when
        // the destination is not yet composed (`beyondViewportPageCount` = 1).
        val delta = (page - currentPage - currentPageOffsetFraction) * size
        if (abs(delta) > 0.5f) animateScrollBy(delta, spec)
    } else {
        animateScrollToPage(page = page, animationSpec = spec)
    }
    if (currentPage != page || abs(currentPageOffsetFraction) > 0.01f) {
        scrollToPage(page)
    }
}

/**
 * One space page with interactive essentials pinning.
 */
@Composable
internal fun SpacePageContainer(
    pageWidthPx: Float,
    space: ZenSpaces.ZenSpace,
    index: Int,
    essentials: List<ZenSpaces.ZenTab>,
    essentialsColumns: EssentialsColumns,
    prevSharesEssentials: Boolean,
    nextSharesEssentials: Boolean,
    pagerState: PagerState,
    spaces: List<ZenSpaces.ZenSpace>,
    swipe: State<SpaceSwipePosition>,
    systemDark: Boolean,
    onDeleteTab: (String) -> Unit,
    onRenameTab: (String, String) -> Unit,
    onMoveTab: (String, String?) -> Unit,
    onPinTab: (String) -> Unit,
    onOpenUrl: (String, String?) -> Unit,
) {
    val offsetInPages = pagerState.getOffsetDistanceInPages(index)
    val minX = offsetInPages * pageWidthPx
    val isVisible = minX > -pageWidthPx + 0.5f && minX < pageWidthPx - 0.5f
    val isPinning = minX < -0.5f && minX > -pageWidthPx + 0.5f && nextSharesEssentials
    val hiddenByNeighbor = minX > 0.5f && prevSharesEssentials

    val xOffsetPx = if (isPinning) -minX else 0f
    val gridOpacity = if (isVisible && !hiddenByNeighbor) 1f else 0f

    Column(Modifier.fillMaxSize()) {
        if (essentials.isNotEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 6.dp)
                    .offset { IntOffset(xOffsetPx.toInt(), 0) }
                    .alpha(gridOpacity),
            ) {
                SwipeEssentialsGrid(
                    tabs = essentials,
                    columns = essentialsColumns,
                    spaces = spaces,
                    swipe = swipe,
                    systemDark = systemDark,
                    onOpenUrl = onOpenUrl,
                    onRenameTab = onRenameTab,
                )
            }
        }

        SpacePageView(
            space = space,
            onDeleteTab = onDeleteTab,
            onRenameTab = onRenameTab,
            onMoveTab = onMoveTab,
            onPinTab = onPinTab,
            onOpenUrl = onOpenUrl,
        )
    }
}

/**
 * One page's essentials, lifted for the backdrop under the finger. Reads the
 * live swipe here, in its own recompose scope: the grid changes on the same
 * frame as the background while the rest of the page keeps its composition.
 */
@Composable
private fun SwipeEssentialsGrid(
    tabs: List<ZenSpaces.ZenTab>,
    columns: EssentialsColumns,
    spaces: List<ZenSpaces.ZenSpace>,
    swipe: State<SpaceSwipePosition>,
    systemDark: Boolean,
    onOpenUrl: (String, String?) -> Unit,
    onRenameTab: (String, String) -> Unit,
) {
    val position = swipe.value
    val fromDark = spaces.getOrNull(position.fromIndex)?.theme?.isDarkTheme ?: systemDark
    val toDark = spaces.getOrNull(position.toIndex)?.theme?.isDarkTheme ?: systemDark
    val tileDark = swipeEssentialsAreDark(fromDark, toDark, position.fraction)
    EssentialsGrid(
        tabs = tabs,
        columns = columns,
        modifier = Modifier.fillMaxWidth(),
        onOpenUrl = onOpenUrl,
        onRenameTab = onRenameTab,
        tileLift = zenColors(tileDark).lift,
        tileDark = tileDark,
    )
}
