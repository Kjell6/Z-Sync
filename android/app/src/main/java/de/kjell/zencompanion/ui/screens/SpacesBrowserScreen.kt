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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.ui.BrowserState
import de.kjell.zencompanion.ui.components.ZenSpaceGradientBackground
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
    onRefresh: () -> Unit,
    onDeleteTab: (String) -> Unit,
    onRenameTab: (String, String) -> Unit,
    onMoveTab: (String, String, String?) -> Unit,
    onPinTab: (String, String) -> Unit,
    onOpenBrowser: (url: String?, title: String?) -> Unit = { _, _ -> },
    onDismissShareTip: () -> Unit = {},
    onDismissSyncSetupHint: () -> Unit = {},
    /** Width of the browser card that covers the spaces while it is open. */
    contentStartInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val spaces = state.snapshot.spaces
    val currentTheme = spaces.getOrNull(state.selectedIndex)?.theme
    var showSyncSetup by remember { mutableStateOf(false) }
    val isDark = currentTheme?.isDarkTheme ?: isSystemInDarkTheme()
    // Resolved once per snapshot so adjacent pages are compared by their
    // effective essentials grid, not just by container guid.
    val essentialsBySpace = remember(state.snapshot) {
        spaces.associate { space ->
            space.id to state.snapshot.essentialsFor(space)
        }
    }

    Box(modifier.fillMaxSize()) {
        // Gradient background follows the selected space and stays stable across theme toggles
        ZenSpaceGradientBackground(theme = currentTheme, darkenDots = isDark)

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
                    Text(
                        text = stringResource(R.string.demo_banner),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = LocalZenColors.current.ink.copy(alpha = 0.7f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(LocalZenColors.current.lift.copy(alpha = 0.65f))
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
                            onSelect = onSelectSpace,
                            onDeleteTab = onDeleteTab,
                            onRenameTab = onRenameTab,
                            onMoveTab = onMoveTab,
                            onPinTab = onPinTab,
                            onOpenUrl = { url, title -> onOpenBrowser(url, title) },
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
                                onSelect = onSelectSpace,
                            )
                        }
                    } else {
                        Spacer(Modifier.homeBottomBarPadding())
                    }
                }
            }


            // One-time share-extension tip, top overlay above everything.
            androidx.compose.animation.AnimatedVisibility(
                visible = state.showShareTip && spaces.isNotEmpty(),
                enter = fadeIn() + androidx.compose.animation.slideInVertically(
                    initialOffsetY = { -it },
                ),
                exit = fadeOut() + androidx.compose.animation.slideOutVertically(
                    targetOffsetY = { -it },
                ),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp, start = 16.dp, end = 16.dp)
                    .widthIn(max = ZenLayout.MaxContentWidth),
            ) {
                ShareExtensionTip(onDismiss = onDismissShareTip)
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
