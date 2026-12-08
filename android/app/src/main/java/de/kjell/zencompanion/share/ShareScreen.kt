package de.kjell.zencompanion.share

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.ui.bookmarks.BookmarkDestinationNames
import de.kjell.zencompanion.ui.components.BookmarkDestinationPicker
import de.kjell.zencompanion.ui.components.BookmarkDestinationPickerStyle
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.components.PinDestination
import de.kjell.zencompanion.ui.components.PinDestinationModel
import de.kjell.zencompanion.ui.components.PinDestinationPicker
import de.kjell.zencompanion.ui.components.PinDestinationPickerStyle
import de.kjell.zencompanion.ui.components.ZenSpaceGradientBackground
import de.kjell.zencompanion.ui.components.SaveKindMenuButton
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenLoadingIndicator
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.liftBorder
import de.kjell.zencompanion.ui.theme.zenMenuItemColors
import de.kjell.zencompanion.ui.sheets.SendToDeviceSheet
import de.kjell.zencompanion.util.Haptics
import de.kjell.zencompanion.util.PageTitle

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import de.kjell.zencompanion.ui.theme.ZenTheme

enum class SharePhase { loading, signedOut, failed, saved, pick, saving, bookmarkSaving }

/** Capsule (fully-rounded pill) used for the share buttons. */
private val Capsule = RoundedCornerShape(50)


/**
 * Port of `ShareSheetView` (the iOS Share Extension): phases loading /
 * signed-out / failed / saved / pick / saving; background is the gradient of
 * the selected space; save button is a full-width ink capsule; success shows a
 * checkmark and auto-closes after 480ms.
 */
@Composable
fun ShareScreen(
    url: String?,
    pageTitle: String,
    spaces: List<ZenSpaces.ZenSpace>,
    selected: PinDestination?,
    phase: SharePhase,
    errorText: String?,
    saveKind: SaveKind = SaveKind.PINNED,
    savedAsPinnedFallback: Boolean = false,
    allowsNormalTabs: Boolean = false,
    /** The last save was a bookmark: its confirmation names bookmarks. */
    bookmarkSaved: Boolean = false,
    bookmarkAlreadySaved: Boolean = false,
    onSelectDestination: (PinDestination) -> Unit,
    onSelectSaveKind: (SaveKind) -> Unit = {},
    onSave: () -> Unit,
    /** A bookmark source is on: "Add to Bookmarks" is offered (signed out too). */
    canBookmark: Boolean = true,
    /** The sheet shows the bookmark form instead of the pin form. */
    bookmarkMode: Boolean = false,
    /** The bookmark form's second button is "Back" (true) or "Cancel". */
    bookmarkModeCanGoBack: Boolean = false,
    bookmarkSources: List<BookmarksSource> = emptyList(),
    bookmarkDestination: BookmarkDestination? = null,
    bookmarkTrees: Map<BookmarksSource, List<BookmarkNode>> = emptyMap(),
    /** Switches into the bookmark form. */
    onAddToBookmark: () -> Unit,
    onSelectBookmarkDestination: (BookmarkDestination) -> Unit = {},
    onSaveBookmark: () -> Unit = {},
    onExitBookmarkMode: () -> Unit = {},
    onCancel: () -> Unit,
    /** Send Tab's provider; null hides the third action. */
    sendTabProvider: SendTabProvider? = null,
) {
    val selectedSpace = spaces.firstOrNull { it.id == selected?.spaceId }
    val isDark = selectedSpace?.theme?.isDarkTheme ?: isSystemInDarkTheme()
    // Saving a bookmark needs no spaces, only a link that can be bookmarked.
    // The scheme check ignores case, exactly like the share activity that let
    // an `HTTPS://…` share in.
    val canAddBookmark = canBookmark && url != null && looksLikeHttpUrl(url)
    val view = LocalView.current
    var sendToDeviceOpen by remember { mutableStateOf(false) }
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !isDark
                isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        // Background = gradient of the SELECTED space, including system bars.
        ZenSpaceGradientBackground(theme = selectedSpace?.theme, darkenDots = isDark)

        ZenTheme(darkTheme = isDark) {
            val colors = LocalZenColors.current
            Box(
                Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
            val showsBookmarkForm = bookmarkMode && canAddBookmark &&
                phase != SharePhase.saved && phase != SharePhase.bookmarkSaving
            if (showsBookmarkForm || (bookmarkMode && phase == SharePhase.bookmarkSaving)) {
                BookmarkForm(
                    url = url,
                    pageTitle = pageTitle,
                    sources = bookmarkSources,
                    destination = bookmarkDestination,
                    trees = bookmarkTrees,
                    saving = phase == SharePhase.bookmarkSaving,
                    canGoBack = bookmarkModeCanGoBack,
                    onSelectDestination = onSelectBookmarkDestination,
                    onSave = onSaveBookmark,
                    onBack = onExitBookmarkMode,
                    onCancel = onCancel,
                )
            } else when (phase) {
                SharePhase.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ZenLoadingIndicator(color = colors.coral)
                }

                SharePhase.signedOut -> StatusView(
                    title = stringResource(R.string.share_signed_out_title),
                    detail = stringResource(R.string.share_signed_out_detail),
                    actionLabel = stringResource(R.string.common_done),
                    onAction = onCancel,
                    // A bookmark is the app's own: it needs no account.
                    secondaryLabel = stringResource(R.string.bookmark_add_to).takeIf { canAddBookmark },
                    onSecondary = onAddToBookmark,
                )

                SharePhase.failed -> StatusView(
                    title = stringResource(R.string.share_failed_title),
                    detail = errorText ?: stringResource(R.string.error_generic),
                    actionLabel = stringResource(R.string.common_done),
                    onAction = onCancel,
                    // The spaces failed, but a bookmark is the app's own list:
                    // a valid link can still be saved without them.
                    secondaryLabel = stringResource(R.string.bookmark_add_to).takeIf { canAddBookmark },
                    onSecondary = onAddToBookmark,
                )

                SharePhase.bookmarkSaving -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ZenLoadingIndicator(color = colors.coral)
                }

                SharePhase.saved -> {
                    if (bookmarkSaved) {
                        StatusView(
                            title = stringResource(
                                if (bookmarkAlreadySaved) {
                                    R.string.bookmark_already_title
                                } else {
                                    R.string.bookmark_saved_title
                                },
                            ),
                            detail = bookmarkDestination?.let {
                                BookmarkDestinationNames.title(it, bookmarkTrees, showsSource = bookmarkSources.size > 1)
                            } ?: headlineTitle(pageTitle, url),
                            systemImageRes = R.drawable.ic_checkmark,
                        )
                    } else {
                        val savedName = if (selectedSpace != null && selected != null) {
                            PinDestinationModel.displayName(destination = selected, space = selectedSpace)
                        } else {
                            stringResource(R.string.share_workspace)
                        }
                        StatusView(
                            title = stringResource(R.string.share_saved_title),
                            detail = if (savedAsPinnedFallback) {
                                stringResource(R.string.save_fallback_normal_off)
                            } else {
                                stringResource(R.string.share_saved_detail, savedName)
                            },
                            systemImageRes = R.drawable.ic_checkmark,
                        )
                    }
                }

                SharePhase.pick, SharePhase.saving -> Picker(
                    url = url,
                    pageTitle = pageTitle,
                    spaces = spaces,
                    selected = selected,
                    saving = phase == SharePhase.saving,
                    hideFolders = saveKind == SaveKind.NORMAL,
                    saveKind = saveKind,
                    allowsNormalTabs = allowsNormalTabs,
                    sendAvailable = sendTabProvider != null && url != null,
                    onSelectDestination = onSelectDestination,
                    onSelectSaveKind = onSelectSaveKind,
                    onSave = onSave,
                    bookmarkAvailable = canAddBookmark,
                    onAddToBookmark = onAddToBookmark,
                    onSendToDevice = { sendToDeviceOpen = true },
                    onCancel = onCancel,
                )
            }

            // A sheet over the share screen; a successful send finishes the
            // whole share, exactly like a successful pin.
            if (sendToDeviceOpen && sendTabProvider != null && url != null) {
                SendToDeviceSheet(
                    provider = sendTabProvider,
                    url = url,
                    title = pageTitle,
                    onDismiss = { sendToDeviceOpen = false },
                    onSent = {
                        sendToDeviceOpen = false
                        onCancel()
                    },
                )
            }
            }
        }
    }
}

@Composable
private fun StatusView(
    title: String,
    detail: String,
    systemImageRes: Int? = null,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    /** A quieter second action under the main one, such as Add to Bookmarks. */
    secondaryLabel: String? = null,
    onSecondary: () -> Unit = {},
) {
    val colors = LocalZenColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
    ) {
        Spacer(Modifier.weight(1f))
        if (systemImageRes != null) {
            Image(
                painter = painterResource(systemImageRes),
                contentDescription = null,
                colorFilter = ColorFilter.tint(colors.ink),
                modifier = Modifier
                    .size(34.dp)
                    .padding(bottom = 2.dp),
            )
        }
        Text(
            title,
            style = ZenType.rounded(22, FontWeight.SemiBold),
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
        Text(
            detail,
            style = ZenType.rounded(16, FontWeight.Normal),
            color = colors.ink62,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 28.dp),
        )
        if (actionLabel != null) {
            Button(
                onClick = onAction,
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.ink,
                    contentColor = colors.paper,
                ),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 8.dp),
            ) {
                Text(
                    text = actionLabel,
                    style = ZenType.rounded(17, FontWeight.SemiBold),
                )
            }
        }
        if (secondaryLabel != null) {
            TextButton(
                onClick = onSecondary,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.textButtonColors(contentColor = colors.ink50),
            ) {
                Text(
                    text = secondaryLabel,
                    style = ZenType.rounded(16, FontWeight.Medium),
                )
            }
        }
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun Picker(
    url: String?,
    pageTitle: String,
    spaces: List<ZenSpaces.ZenSpace>,
    selected: PinDestination?,
    saving: Boolean,
    hideFolders: Boolean,
    saveKind: SaveKind,
    allowsNormalTabs: Boolean,
    sendAvailable: Boolean,
    bookmarkAvailable: Boolean,
    onSelectDestination: (PinDestination) -> Unit,
    onSelectSaveKind: (SaveKind) -> Unit,
    onSave: () -> Unit,
    onAddToBookmark: () -> Unit,
    onSendToDevice: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = LocalZenColors.current
    val context = LocalContext.current
    val selectedSpace = spaces.firstOrNull { it.id == selected?.spaceId }
    val canSave = selectedSpace != null && url != null && !saving

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
    ) {
        // The sheet's own actions, in one menu: a bookmark when a source is
        // on, and the device list only when there is somewhere to send the tab.
        Row(
            horizontalArrangement = Arrangement.End,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp),
        ) {
            if (bookmarkAvailable || (sendAvailable && url != null)) {
                ShareActionsButton(
                    bookmarkAvailable = bookmarkAvailable,
                    sendAvailable = sendAvailable && url != null,
                    enabled = !saving,
                    onAddToBookmark = onAddToBookmark,
                    onSendToDevice = onSendToDevice,
                )
            }
        }

        Spacer(Modifier.height(20.dp).weight(0.6f))

        Favicon(urlString = url ?: "", size = 72.dp)
        Spacer(Modifier.height(18.dp))

        Text(
            text = headlineTitle(pageTitle, url),
            style = ZenType.rounded(22, FontWeight.SemiBold),
            color = colors.ink,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 28.dp),
        )

        url?.let { urlText ->
            Text(
                text = urlText,
                style = ZenType.rounded(14, FontWeight.Normal),
                color = colors.ink45,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 32.dp).padding(top = 6.dp),
            )
        }

        // Destination picker capsule backed by a dropdown menu (port of the
        // iOS PinDestinationMenuButton): spaces on top, divider, then a
        // "Pin to Folder…" item that opens a nested menu with per-space
        // groups where folders appear as indented plain-text rows.
        var menuOpen by remember { mutableStateOf(false) }
        var folderMenuOpen by remember { mutableStateOf(false) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            PinDestinationPicker(
                spaces = spaces,
                selected = selected,
                isSpaceMenuOpen = menuOpen,
                isFolderMenuOpen = folderMenuOpen,
                onSelect = { destination ->
                    Haptics.perform(context, Haptics.Kind.SELECTION)
                    onSelectDestination(destination)
                },
                onSpaceMenuOpenChange = { menuOpen = it },
                onFolderMenuOpenChange = { folderMenuOpen = it },
                onMenuWillOpen = {},
                onMenuDidDismiss = {},
                modifier = Modifier.weight(1f, fill = false),
                style = PinDestinationPickerStyle.ShareCapsule,
                hideFolders = hideFolders,
                // The write is already in flight; changing the destination
                // now could only contradict what is being written.
                enabled = !saving,
            )

            if (allowsNormalTabs) {
                SaveKindMenuButton(
                    selected = saveKind,
                    onSelect = onSelectSaveKind,
                    modifier = Modifier.padding(top = 28.dp),
                    enabled = !saving,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp),
        ) {
            // Save: native button with the app's capsule look (disabled at 28% ink).
            Button(
                onClick = onSave,
                enabled = canSave && !saving,
                shapes = ButtonDefaults.shapes(shape = Capsule),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.ink,
                    contentColor = colors.paper,
                    disabledContainerColor = colors.ink28,
                    disabledContentColor = colors.paper,
                ),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (saving) {
                    ZenLoadingIndicator(color = colors.paper, modifier = Modifier.size(22.dp))
                } else {
                    Text(
                        text = stringResource(
                            if (saveKind == SaveKind.NORMAL) R.string.share_save_normal else R.string.share_save,
                        ),
                        style = ZenType.rounded(17, FontWeight.SemiBold),
                    )
                }
            }

            TextButton(
                onClick = onCancel,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.textButtonColors(contentColor = colors.ink50),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.common_cancel),
                    style = ZenType.rounded(16, FontWeight.Medium),
                )
            }
        }
    }
}

/**
 * The sheet's bookmark form: the pin form's layout with the bookmark
 * destination pill in the space pill's place and "Save Bookmark" in the Pin
 * button's place. Under it, "Back" returns to the pin form; without one
 * (signed out, no spaces) it is "Cancel", which closes the sheet.
 */
@Composable
private fun BookmarkForm(
    url: String?,
    pageTitle: String,
    sources: List<BookmarksSource>,
    destination: BookmarkDestination?,
    trees: Map<BookmarksSource, List<BookmarkNode>>,
    saving: Boolean,
    canGoBack: Boolean,
    onSelectDestination: (BookmarkDestination) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = LocalZenColors.current
    val context = LocalContext.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxSize(),
    ) {
        // Same height as the pin form's action row, so nothing jumps.
        Spacer(Modifier.height(56.dp))
        Spacer(Modifier.height(20.dp).weight(0.6f))

        Favicon(urlString = url ?: "", size = 72.dp)
        Spacer(Modifier.height(18.dp))

        Text(
            text = headlineTitle(pageTitle, url),
            style = ZenType.rounded(22, FontWeight.SemiBold),
            color = colors.ink,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 28.dp),
        )

        url?.let { urlText ->
            Text(
                text = urlText,
                style = ZenType.rounded(14, FontWeight.Normal),
                color = colors.ink45,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 32.dp).padding(top = 6.dp),
            )
        }

        BookmarkDestinationPicker(
            destination = destination,
            sources = sources,
            trees = trees,
            onSelect = {
                Haptics.perform(context, Haptics.Kind.SELECTION)
                onSelectDestination(it)
            },
            modifier = Modifier.padding(horizontal = 24.dp).padding(top = 28.dp),
            style = BookmarkDestinationPickerStyle.ShareCapsule,
            enabled = !saving,
        )

        Spacer(Modifier.weight(1f))

        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 28.dp),
        ) {
            Button(
                onClick = onSave,
                enabled = url != null && destination != null && !saving,
                shapes = ButtonDefaults.shapes(shape = Capsule),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.ink,
                    contentColor = colors.paper,
                    disabledContainerColor = colors.ink28,
                    disabledContentColor = colors.paper,
                ),
                contentPadding = PaddingValues(vertical = 16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (saving) {
                    ZenLoadingIndicator(color = colors.paper, modifier = Modifier.size(22.dp))
                } else {
                    Text(
                        text = stringResource(R.string.share_save_bookmark),
                        style = ZenType.rounded(17, FontWeight.SemiBold),
                    )
                }
            }

            TextButton(
                onClick = if (canGoBack) onBack else onCancel,
                enabled = !saving,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.textButtonColors(contentColor = colors.ink50),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(if (canGoBack) R.string.common_back else R.string.common_cancel),
                    style = ZenType.rounded(16, FontWeight.Medium),
                )
            }
        }
    }
}

/** Port of `headlineTitle`: real page title, otherwise the host. */
internal fun headlineTitle(pageTitle: String, url: String?): String =
    PageTitle.headline(pageTitle, url)

/**
 * The sheet's corner chip: one menu for what the sheet can do besides a save.
 * "Add to Bookmarks" always, "Send to Device…" only where the tab can go
 * somewhere. Small and round, filled like the destination capsule.
 */
@Composable
private fun ShareActionsButton(
    bookmarkAvailable: Boolean,
    sendAvailable: Boolean,
    enabled: Boolean,
    onAddToBookmark: () -> Unit,
    onSendToDevice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalZenColors.current
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            onClick = { open = true },
            enabled = enabled,
            shape = CircleShape,
            color = colors.lift,
            border = liftBorder(),
            modifier = Modifier
                .size(40.dp)
                .alpha(if (enabled) 1f else 0.55f),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.MoreHoriz,
                    contentDescription = stringResource(R.string.browser_more),
                    tint = colors.ink,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        ZenMenu(expanded = open, onDismissRequest = { open = false }) {
            val count = listOf(bookmarkAvailable, sendAvailable).count { it }
            ZenMenuGroup(index = 0, count = 1) {
                if (bookmarkAvailable) ZenMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.bookmark_add_to),
                            style = ZenType.rounded(15, FontWeight.Medium),
                        )
                    },
                    onClick = {
                        open = false
                        onAddToBookmark()
                    },
                    index = 0,
                    count = count,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.BookmarkAdd,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    colors = zenMenuItemColors(iconColor = colors.ink),
                )
                if (sendAvailable) {
                    ZenMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.send_tab_title),
                                style = ZenType.rounded(15, FontWeight.Medium),
                            )
                        },
                        onClick = {
                            open = false
                            onSendToDevice()
                        },
                        index = count - 1,
                        count = count,
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Devices,
                                contentDescription = null,
                                tint = colors.ink,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        colors = zenMenuItemColors(iconColor = colors.ink),
                    )
                }
            }
        }
    }
}
