package de.kjell.zencompanion.share

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.SaveKind
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.ui.bookmarks.BookmarkDestinationNames
import de.kjell.zencompanion.ui.components.BookmarkSourceIcon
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
    bookmarkSources: List<BookmarksSource> = emptyList(),
    bookmarkDestination: BookmarkDestination? = null,
    bookmarkTrees: Map<BookmarksSource, List<BookmarkNode>> = emptyMap(),
    /** The bookmark form's title field. */
    bookmarkTitle: String = "",
    /** The bookmark form's Save is ready. */
    canSaveBookmark: Boolean = false,
    /** Switches into the bookmark form. */
    onAddToBookmark: () -> Unit,
    onSelectBookmarkDestination: (BookmarkDestination) -> Unit = {},
    onBookmarkTitleChange: (String) -> Unit = {},
    /** Saves the link under the form's (possibly edited) title. */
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
    // The bookmark form takes the picker's place, exactly like iOS's
    // `isPickingBookmark` check ahead of the phase switch.
    val showsBookmarkForm = bookmarkMode && canAddBookmark && url != null &&
        phase != SharePhase.saved
    val canReturnToPin = spaces.isNotEmpty()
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
            if (showsBookmarkForm) {
                BookmarkPicker(
                    url = url,
                    bookmarkTitle = bookmarkTitle,
                    onBookmarkTitleChange = onBookmarkTitleChange,
                    sources = bookmarkSources,
                    destination = bookmarkDestination,
                    trees = bookmarkTrees,
                    saving = phase == SharePhase.bookmarkSaving,
                    canSave = canSaveBookmark,
                    errorText = errorText,
                    canReturnToPin = canReturnToPin,
                    sendAvailable = sendTabProvider != null,
                    onSelectDestination = onSelectBookmarkDestination,
                    onSave = onSaveBookmark,
                    onPinToSpace = onExitBookmarkMode,
                    onSendToDevice = { sendToDeviceOpen = true },
                    onCancel = onCancel,
                )
            } else {
                when (phase) {
                    SharePhase.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ZenLoadingIndicator(color = colors.accent)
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
                        systemImageRes = R.drawable.ic_warning_triangle,
                        actionLabel = stringResource(R.string.common_done),
                        onAction = onCancel,
                        // The spaces failed, but a bookmark is the app's own list:
                        // a valid link can still be saved without them.
                        secondaryLabel = stringResource(R.string.bookmark_add_to).takeIf { canAddBookmark },
                        onSecondary = onAddToBookmark,
                    )

                    SharePhase.bookmarkSaving -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ZenLoadingIndicator(color = colors.accent)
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
                                // Already saved: the bookmark may sit in
                                // another folder, so naming the requested one
                                // would be wrong. The page names it instead.
                                detail = if (bookmarkAlreadySaved) {
                                    headlineTitle(pageTitle, url)
                                } else {
                                    bookmarkDestination?.let {
                                        BookmarkDestinationNames.title(
                                            it,
                                            bookmarkTrees,
                                            showsSource = bookmarkSources.size > 1,
                                        )
                                    } ?: headlineTitle(pageTitle, url)
                                },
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
            style = MaterialTheme.typography.headlineSmall,
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
        Text(
            detail,
            style = MaterialTheme.typography.bodyLarge,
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
                    style = MaterialTheme.typography.titleMedium,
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
                    style = MaterialTheme.typography.bodyLarge,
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
                    bookmarkMode = false,
                    bookmarkAvailable = bookmarkAvailable,
                    pinAvailable = false,
                    sendAvailable = sendAvailable && url != null,
                    enabled = !saving,
                    onAddToBookmark = onAddToBookmark,
                    onPinToSpace = {},
                    onSendToDevice = onSendToDevice,
                )
            }
        }

        Spacer(Modifier.height(20.dp).weight(0.6f))

        Favicon(urlString = url ?: "", size = 72.dp)
        Spacer(Modifier.height(18.dp))

        Text(
            text = headlineTitle(pageTitle, url),
            style = MaterialTheme.typography.headlineSmall,
            color = colors.ink,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 28.dp),
        )

        url?.let { urlText ->
            Text(
                text = urlText,
                style = MaterialTheme.typography.bodyMedium,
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
                        style = MaterialTheme.typography.titleMedium,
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
                    style = MaterialTheme.typography.bodyLarge,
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
 * In Pin mode "Add to Bookmarks" (where a source is on) switches to the
 * bookmark form; in bookmark mode "Pin Tab" goes back to the space picker,
 * where one exists. "Send to Device…" shows wherever the tab can go somewhere.
 * Small and round, filled like the destination capsule.
 */
@Composable
private fun ShareActionsButton(
    /** The sheet is in its bookmark form. */
    bookmarkMode: Boolean,
    /** Pin mode: "Add to Bookmarks" is offered. */
    bookmarkAvailable: Boolean,
    /** Bookmark mode: back to the space picker is offered. */
    pinAvailable: Boolean,
    sendAvailable: Boolean,
    enabled: Boolean,
    onAddToBookmark: () -> Unit,
    onPinToSpace: () -> Unit,
    onSendToDevice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalZenColors.current
    var open by remember { mutableStateOf(false) }
    val showsPin = bookmarkMode && pinAvailable
    val showsBookmark = !bookmarkMode && bookmarkAvailable
    Box(modifier) {
        FilledTonalIconButton(
            onClick = { open = true },
            enabled = enabled,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.lift,
                contentColor = colors.ink,
            ),
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.MoreHoriz,
                contentDescription = stringResource(R.string.browser_more),
                modifier = Modifier.size(20.dp),
            )
        }
        ZenMenu(expanded = open, onDismissRequest = { open = false }) {
            val count = listOf(showsPin, showsBookmark, sendAvailable).count { it }
            ZenMenuGroup(index = 0, count = 1) {
                if (showsPin) ZenMenuItem(
                    text = {
                        Text(
                            text = stringResource(R.string.share_save),
                            style = ZenType.rounded(15, FontWeight.Medium),
                        )
                    },
                    onClick = {
                        open = false
                        onPinToSpace()
                    },
                    index = 0,
                    count = count,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.PushPin,
                            contentDescription = null,
                            tint = colors.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    colors = zenMenuItemColors(iconColor = colors.ink),
                )
                if (showsBookmark) ZenMenuItem(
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

/**
 * Bookmark mode: the Pin screen's page header with an editable title, then
 * where the bookmark goes as a list on the sheet itself. The corner menu
 * switches between Pin and Bookmark; the last one used is where the next
 * share opens.
 *
 * iOS: `bookmarkPicker` in `ShareSheetView.swift`.
 */
@Composable
private fun BookmarkPicker(
    url: String?,
    bookmarkTitle: String,
    onBookmarkTitleChange: (String) -> Unit,
    sources: List<BookmarksSource>,
    destination: BookmarkDestination?,
    trees: Map<BookmarksSource, List<BookmarkNode>>,
    saving: Boolean,
    canSave: Boolean,
    errorText: String?,
    canReturnToPin: Boolean,
    sendAvailable: Boolean,
    onSelectDestination: (BookmarkDestination) -> Unit,
    onSave: () -> Unit,
    onPinToSpace: () -> Unit,
    onSendToDevice: () -> Unit,
    onCancel: () -> Unit,
) {
    val colors = LocalZenColors.current
    val context = LocalContext.current
    val chosen = destination ?: sources.firstOrNull()?.let { BookmarkDestination(it) }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        // The share activity is edge-to-edge and the form has no resize
        // support of its own (adjustResize crashes the IME on API 26/27):
        // lift it above the keyboard and let the whole form scroll, so the
        // title, a folder and Save/Cancel stay reachable.
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        // The corner menu stays in both modes: it is the only way to switch.
        Row(
            horizontalArrangement = Arrangement.End,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp),
        ) {
            if (canReturnToPin || sendAvailable) {
                ShareActionsButton(
                    bookmarkMode = true,
                    bookmarkAvailable = false,
                    pinAvailable = canReturnToPin,
                    sendAvailable = sendAvailable,
                    enabled = !saving,
                    onAddToBookmark = {},
                    onPinToSpace = onPinToSpace,
                    onSendToDevice = onSendToDevice,
                )
            }
        }

        Spacer(Modifier.height(20.dp))

        Favicon(urlString = url ?: "", size = 72.dp)
        Spacer(Modifier.height(18.dp))

        // A bookmark keeps the name it is saved under: the title is the
        // field, in the header's own type.
        BookmarkTitleField(
            title = bookmarkTitle,
            onTitleChange = onBookmarkTitleChange,
            enabled = !saving,
        )

        url?.let { urlText ->
            Text(
                text = urlText,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.ink45,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 32.dp).padding(top = 6.dp),
            )
        }

        if (sources.size > 1 && chosen != null) {
            BookmarkSourceChips(
                sources = sources,
                selected = chosen.source,
                enabled = !saving,
                onSelect = { source ->
                    if (source != chosen.source) {
                        Haptics.perform(context, Haptics.Kind.SELECTION)
                        onSelectDestination(BookmarkDestination(source))
                    }
                },
            )
            Spacer(Modifier.height(14.dp))
        } else {
            Spacer(Modifier.height(24.dp))
        }

        if (chosen != null) {
            BookmarkPlacesCard(
                destination = chosen,
                trees = trees,
                enabled = !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                onSelect = { picked ->
                    Haptics.perform(context, Haptics.Kind.SELECTION)
                    onSelectDestination(picked)
                },
            )
        }

        if (errorText != null) {
            Text(
                text = errorText,
                style = ZenType.rounded(13, FontWeight.Normal),
                color = colors.ink70,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 28.dp).padding(top = 8.dp),
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .padding(top = 12.dp, bottom = 28.dp),
        ) {
            // Save: the Pin button's look, labelled for a bookmark.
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
                        text = stringResource(R.string.bookmark_save_button),
                        style = MaterialTheme.typography.titleMedium,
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
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

/** The page's title as the header's own type, centred, with a quiet hint. */
@Composable
private fun BookmarkTitleField(
    title: String,
    onTitleChange: (String) -> Unit,
    enabled: Boolean,
) {
    val colors = LocalZenColors.current
    val style = MaterialTheme.typography.headlineSmall
    BasicTextField(
        value = title,
        onValueChange = onTitleChange,
        enabled = enabled,
        textStyle = style.copy(color = colors.ink, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        maxLines = 3,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp),
        decorationBox = { inner ->
            if (title.isEmpty()) {
                Text(
                    text = stringResource(R.string.bookmarks_rename_placeholder),
                    style = style,
                    color = colors.ink38,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            inner()
        },
    )
}

/**
 * Z-Sync or Zen, as two chips under the page: the chosen one filled with the
 * accent, the other one the Pin pill's tonal fill.
 */
@Composable
private fun BookmarkSourceChips(
    sources: List<BookmarksSource>,
    selected: BookmarksSource,
    enabled: Boolean,
    onSelect: (BookmarksSource) -> Unit,
) {
    val colors = LocalZenColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        sources.forEach { source ->
            val on = source == selected
            Surface(
                onClick = { onSelect(source) },
                enabled = enabled,
                shape = Capsule,
                color = if (on) colors.accent else colors.lift,
                contentColor = if (on) colors.paper else colors.ink,
                modifier = Modifier.semantics { this.selected = on },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    val tint = if (on) colors.paper else colors.ink
                    BookmarkSourceIcon(source = source, size = 14.dp, tint = tint)
                    Text(
                        text = BookmarkDestinationNames.shortTitle(source),
                        style = ZenType.rounded(15, if (on) FontWeight.SemiBold else FontWeight.Medium),
                        color = tint,
                    )
                }
            }
        }
    }
}

/**
 * Every place of the chosen source, on one rounded card: the source's root,
 * then its folders indented by depth. The chosen one carries a checkmark.
 */
@Composable
private fun BookmarkPlacesCard(
    destination: BookmarkDestination,
    trees: Map<BookmarksSource, List<BookmarkNode>>,
    enabled: Boolean,
    onSelect: (BookmarkDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalZenColors.current
    val source = destination.source
    val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
    val folders = BookmarkDestinationNames.folders(trees[source].orEmpty(), source, folderFallback)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(colors.lift),
    ) {
        // No inner scroll: the whole bookmark form scrolls as one, so the
        // keyboard never traps the Save and Cancel row below the fold.
        Column {
            BookmarkPlaceRow(
                title = stringResource(R.string.bookmarks_title),
                depth = 0,
                selected = destination.folderId == null,
                first = true,
                enabled = enabled,
                leading = { BookmarkSourceIcon(source = source, size = 17.dp, tint = colors.ink70) },
                onClick = { onSelect(BookmarkDestination(source)) },
            )
            folders.forEach { folder ->
                BookmarkPlaceRow(
                    title = folder.name,
                    depth = folder.depth + 1,
                    selected = destination.folderId == folder.id,
                    first = false,
                    enabled = enabled,
                    leading = {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = null,
                            tint = colors.ink70,
                            modifier = Modifier.size(17.dp),
                        )
                    },
                    onClick = { onSelect(BookmarkDestination(source, folder.id)) },
                )
            }
        }
    }
}

@Composable
private fun BookmarkPlaceRow(
    title: String,
    depth: Int,
    selected: Boolean,
    first: Boolean,
    enabled: Boolean,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val colors = LocalZenColors.current
    Column(Modifier.fillMaxWidth()) {
        if (!first) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.ink.copy(alpha = 0.1f),
                modifier = Modifier.padding(start = 16.dp),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clickable(enabled = enabled, onClick = onClick)
                .semantics { this.selected = selected }
                .padding(start = (16 + depth * 18).dp, end = 18.dp),
        ) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.CenterStart) { leading() }
            Spacer(Modifier.width(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = colors.ink,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}
