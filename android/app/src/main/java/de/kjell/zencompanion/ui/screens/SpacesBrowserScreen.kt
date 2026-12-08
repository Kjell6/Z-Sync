package de.kjell.zencompanion.ui.screens

import de.kjell.zencompanion.ui.theme.ZenLayout
import androidx.compose.foundation.layout.widthIn
import androidx.annotation.StringRes
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.BrowserState
import de.kjell.zencompanion.ui.components.ZenSpaceGradientBackground
import de.kjell.zencompanion.ui.components.ZenSpaceSwipeBackground
import de.kjell.zencompanion.ui.sheets.SyncSetupSheet
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenTheme

/** Least air between the home screen's last row and the screen edge. */
private val HomeMinBottomGap = 16.dp

/**
 * Navigation-bar padding with a floor: when the gesture bar is hidden the
 * inset is 0 and the last row would sit flush on the screen edge (#111).
 */
@Composable
internal fun Modifier.homeBottomBarPadding(): Modifier =
    windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets(bottom = HomeMinBottomGap)))

/**
 * Native Material 3 Spaces Browser Screen.
 * The essentials grid and the space switcher, without a top action bar: the
 * browser's own chrome carries History and Settings now. Refresh via
 * pull-to-refresh.
 *
 * Signed out it keeps the same layout: the account's content is a skeleton in
 * its real shape and [SignedOutHome]'s card starts the sign-in flow.
 *
 * The browser is the app's screen now and lies over this one as a card, so the
 * content starts after the strip the card covers.
 */
@Composable
fun SpacesBrowserScreen(
    /** Signed out, the account's content is a skeleton and the card offers sign-in. */
    signedIn: Boolean = true,
    isDemo: Boolean,
    state: BrowserState,
    essentialsColumns: EssentialsColumns,
    @StringRes sessionNotice: Int? = null,
    onSignIn: () -> Unit = {},
    onOpenSignInHelp: () -> Unit = {},
    onEnterDemo: () -> Unit = {},
    onSelectSpace: (Int) -> Unit,
    /** One bookmarks page per effective source, before the first space (Custom, then Zen). */
    bookmarkSources: List<BookmarksSource> = emptyList(),
    /** Jumps to a bookmarks page of the pager (its index), or opens the bookmarks sheet. */
    onShowBookmarks: (Int) -> Unit = {},
    onRefresh: () -> Unit,
    onDeleteTab: (String) -> Unit,
    onRenameTab: (String, String) -> Unit,
    onMoveTab: (String, String, String?) -> Unit,
    onPinTab: (String, String) -> Unit,
    onOpenBrowser: (url: String?, title: String?) -> Unit = { _, _ -> },
    onDismissSyncSetupHint: () -> Unit = {},
    /** Width of the browser card that covers the spaces while it is open. */
    contentStartInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val spaces = state.snapshot.spaces
    // The bookmarks page has no theme of its own: it keeps the app's neutral
    // ground and system dark mode, so it blends into the first space's swipe.
    val currentTheme = if (state.showingBookmarks && bookmarkSources.isNotEmpty()) null else spaces.getOrNull(state.selectedIndex)?.theme
    var showSyncSetup by remember { mutableStateOf(false) }
    val systemDark = isSystemInDarkTheme()
    val isDark = currentTheme?.isDarkTheme ?: systemDark
    // Owned here, not in the pager, so the background below can read the live
    // offset and blend with the finger. Created on the first composition, when
    // the cached snapshot (and the restored index) is already in state.
    val pagerState = rememberPagerState(
        initialPage = pagerPageFor(
            state.selectedIndex.coerceIn(0, (spaces.size - 1).coerceAtLeast(0)),
            state.bookmarksPage,
            bookmarkSources.size,
        ),
        initialPageOffsetFraction = 0f,
        pageCount = { spaces.size + bookmarkSources.size },
    )
    // The live pager position, and with it the background blend and the
    // essentials' lift. Kept as a State so only the background and the
    // essentials read it: the rest of the screen does not recompose per frame
    // while a swipe is in flight.
    val bookmarkPageCount = bookmarkSources.size
    val swipe = remember(pagerState, spaces, bookmarkPageCount) {
        derivedStateOf {
            spaceSwipePositionForPager(
                pagerState.currentPage + pagerState.currentPageOffsetFraction,
                spaces.size,
                bookmarkPageCount,
            )
        }
    }
    // Resolved once per snapshot so adjacent pages are compared by their
    // effective essentials grid, not just by container guid.
    val essentialsBySpace = remember(state.snapshot) {
        spaces.associate { space ->
            space.id to state.snapshot.essentialsFor(space)
        }
    }

    Box(modifier.fillMaxSize()) {
        SpacesBackdrop(
            swipe = swipe,
            spaces = spaces,
            systemDark = systemDark,
            settledTheme = currentTheme,
            settledIsDark = isDark,
        )

        ZenTheme(darkTheme = isDark) {
            Column(
                Modifier
                    .fillMaxSize()
                    // The browser card covers the leading strip: the content
                    // starts after it, the background keeps the full screen.
                    .padding(start = contentStartInset)
                    .statusBarsPadding(),
                verticalArrangement = Arrangement.SpaceBetween,
                // On a tablet or an unfolded foldable the content keeps to a
                // centred column; only the background reaches the edges.
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (isDemo) {
                    val zen = LocalZenColors.current
                    Text(
                        text = stringResource(R.string.demo_banner),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = zen.ink.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            // A band of the palette, never the old fixed light
                            // strip: in dark mode it is the cell's near-black,
                            // so the demo notice sits on the page instead of
                            // glowing above it. In light mode it stays the
                            // faint ink veil.
                            .background(if (zen.isDark) zen.cell else zen.ink.copy(alpha = 0.06f))
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
                if (!signedIn) {
                    SignedOutHome(
                        essentialsColumns = essentialsColumns,
                        sessionNotice = sessionNotice,
                        onSignIn = onSignIn,
                        onOpenHelp = onOpenSignInHelp,
                        onEnterDemo = onEnterDemo,
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(max = ZenLayout.MaxContentWidth),
                    )
                } else if (spaces.isEmpty()) {
                    Spacer(Modifier.weight(1f))
                    if (state.zeroSpaces) {
                        ZeroSpacesHelp(
                            loading = state.loading,
                            onSetup = { showSyncSetup = true },
                            onRetry = onRefresh,
                        )
                    } else {
                        StateArea(
                            loading = state.loading,
                            errorRes = state.loadErrorRes,
                            onRetry = onRefresh,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                } else {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = state.showSyncSetupHint,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        SyncSetupHint(
                            onOpen = { showSyncSetup = true },
                            onDismiss = onDismissSyncSetupHint,
                            modifier = Modifier
                                .widthIn(max = ZenLayout.MaxContentWidth)
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(bottom = 8.dp),
                        )
                    }

                    // Pull-to-refresh wraps the pager
                    @OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
                    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                        isRefreshing = state.loading,
                        onRefresh = onRefresh,
                        modifier = Modifier.weight(1f),
                    ) {
                        SpacesPager(
                            spaces = spaces,
                            essentialsBySpace = essentialsBySpace,
                            essentialsColumns = essentialsColumns,
                            selectedIndex = state.selectedIndex,
                            bookmarkSources = bookmarkSources,
                            bookmarksPage = state.bookmarksPage,
                            onSelect = onSelectSpace,
                            onShowBookmarks = onShowBookmarks,
                            onDeleteTab = onDeleteTab,
                            onRenameTab = onRenameTab,
                            onMoveTab = onMoveTab,
                            onPinTab = onPinTab,
                            onOpenUrl = { url, title -> onOpenBrowser(url, title) },
                            pagerState = pagerState,
                            swipe = swipe,
                            systemDark = systemDark,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                // Bottom: the space switcher. The disclaimer that used to sit
                // here lives in Settings (About); repeating it on the home
                // screen only cost a row of height. Signed out the switcher is
                // part of the skeleton, so nothing goes below the content.
                if (signedIn) {
                    if (spaces.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .widthIn(max = ZenLayout.MaxContentWidth)
                                .fillMaxWidth()
                                .homeBottomBarPadding(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // Sits between the content and the switcher: the dock
                            // keeps its shape and the text never reads as part of
                            // the toolbar below it.
                            StatusLine(state = state, onRetry = onRefresh)
                            SpaceSwitcher(
                                spaces = spaces,
                                selectedIndex = state.selectedIndex,
                                bookmarkSources = bookmarkSources,
                                bookmarksPage = state.bookmarksPage,
                                onSelect = onSelectSpace,
                                onShowBookmarks = onShowBookmarks,
                            )
                        }
                    } else if (bookmarkSources.isNotEmpty()) {
                        BookmarksEntryRow(onOpen = { onShowBookmarks(0) })
                    }
                } else if (BookmarksSource.LOCAL in bookmarkSources) {
                    // The account's content is a skeleton, but the Custom
                    // bookmarks are this device's own: they stay reachable.
                    BookmarksEntryRow(onOpen = { onShowBookmarks(0) })
                }
            }
        }
    }

    // Step-by-step sidebar sync setup, opened from the hint or the zero state.
    if (showSyncSetup) {
        SyncSetupSheet(
            onDismiss = { showSyncSetup = false },
            onRefresh = {
                showSyncSetup = false
                onRefresh()
            },
        )
    }
}

/**
 * The way into the bookmarks page where there is no pager to swipe: signed
 * out, or an account without spaces. A quiet row at the bottom, in the
 * switcher's place.
 */
@Composable
private fun BookmarksEntryRow(onOpen: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .widthIn(max = ZenLayout.MaxContentWidth)
            .fillMaxWidth()
            .homeBottomBarPadding()
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.BookmarkBorder,
            contentDescription = null,
            tint = ink.copy(alpha = 0.7f),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.bookmarks_title),
            style = MaterialTheme.typography.bodyLarge,
            color = ink,
        )
    }
}

/**
 * The backdrop for the live pager position: the two spaces the swipe sits
 * between, blended by how far the finger has carried the page. Reads [swipe]
 * in its own composition, so a drag repaints the background without
 * recomposing the screen in front of it.
 */
@Composable
private fun SpacesBackdrop(
    swipe: State<SpaceSwipePosition>,
    spaces: List<ZenSpaces.ZenSpace>,
    systemDark: Boolean,
    settledTheme: ZenSpaces.ZenSpaceTheme?,
    settledIsDark: Boolean,
) {
    if (spaces.isEmpty()) {
        // Nothing to swipe between: the selected space's own backdrop.
        ZenSpaceGradientBackground(theme = settledTheme, darkenDots = settledIsDark)
        return
    }
    val position = swipe.value
    val fromTheme = spaces.getOrNull(position.fromIndex)?.theme
    val toTheme = spaces.getOrNull(position.toIndex)?.theme
    ZenSpaceSwipeBackground(
        from = fromTheme,
        to = toTheme,
        fromDark = fromTheme?.isDarkTheme ?: systemDark,
        toDark = toTheme?.isDarkTheme ?: systemDark,
        fraction = position.fraction,
    )
}

/**
 * A quiet line between the content and the space switcher, shown only when a
 * delete or a refresh over cached spaces failed. Sitting above the switcher
 * keeps it out of the toolbar; mirrors iOS `statusLine`.
 */
@Composable
private fun StatusLine(state: BrowserState, onRetry: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val deleteError = state.deleteErrorRes
    when {
        deleteError != null -> Text(
            text = stringResource(R.string.home_delete_failed) + " " + stringResource(deleteError),
            style = MaterialTheme.typography.labelMedium,
            color = ink.copy(alpha = 0.7f),
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(horizontal = 20.dp)
                .padding(bottom = 2.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        state.loadErrorRes != null && !state.loading -> Text(
            text = stringResource(R.string.home_refresh_failed),
            style = MaterialTheme.typography.labelMedium,
            color = ink.copy(alpha = 0.55f),
            modifier = Modifier
                .clickable(role = Role.Button, onClick = onRetry)
                .padding(horizontal = 20.dp, vertical = 4.dp),
        )
    }
}
