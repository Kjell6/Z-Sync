package de.kjell.zencompanion.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.theme.ZenLoadingIndicator
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.rememberAnchoredMenuPositionProvider
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.rowPressFeedback
import de.kjell.zencompanion.ui.theme.rowTitleMaxLines
import de.kjell.zencompanion.ui.theme.zenSelectedListItemColors
import de.kjell.zencompanion.ui.theme.zenMenuItemColors
import de.kjell.zencompanion.ui.sendtab.SendToDeviceMenu
import de.kjell.zencompanion.webapp.shareUrl

internal fun displayTitle(tab: ZenSpaces.ZenTab): String = tab.displayTitle

internal fun renameSeed(tab: ZenSpaces.ZenTab): String {
    val label = tab.staticLabel?.trim().orEmpty()
    if (label.isNotEmpty()) return label
    return tab.title.trim()
}

/**
 * Native Material 3 Split Row.
 * One row whose width is divided into equal panes — one per split member —
 * each individually tappable. A vertical divider separates the panes; the
 * long titles fade out at their right edge instead of ellipsizing.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SplitRow(
    split: ZenSpaces.ZenSplit,
    modifier: Modifier = Modifier,
    onDelete: () -> Unit = {},
    onOpenUrl: ((String, String?) -> Unit)? = null,
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val deleteText = stringResource(R.string.tabs_unsplit)
    val source = remember { MutableInteractionSource() }

    Surface(
        color = Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .rowPressFeedback(source)
            .fillMaxWidth()
            .heldRowMark(menuOpen)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                interactionSource = source,
                indication = ripple(color = MaterialTheme.colorScheme.onSurface),
                onClick = {},
                onLongClick = { menuOpen = true },
            )
            .semantics {
                customActions = listOf(CustomAccessibilityAction(deleteText) { onDelete(); true })
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                // Horizontal inset comes from the caller (20dp), matching the
                // space header; no extra internal padding.
                .padding(vertical = 9.dp),
        ) {
            split.tabs.forEachIndexed { index, tab ->
                if (index > 0) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .height(24.dp)
                            .width(1.dp)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)),
                    )
                    Spacer(Modifier.width(8.dp))
                }
                SplitCell(
                    tab = tab,
                    modifier = Modifier.weight(1f),
                    onOpenUrl = { url, title ->
                        if (onOpenUrl != null) onOpenUrl(url, title) else openURLExternally(context, url)
                    },
                    // The cell consumes the press, so it must open the row's
                    // menu itself or "Unsplit tabs" is unreachable by touch.
                    onLongPress = { menuOpen = true },
                )
            }
        }

        ZenMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            positionProvider = rememberAnchoredMenuPositionProvider(),
        ) {
            ZenMenuGroup(index = 0, count = 1) {
                ZenMenuItem(
                    text = {
                        Text(
                            deleteText,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    },
                    index = 0,
                    count = 1,
                    leadingIcon = {
                        Icon(
                            imageVector = SplitRowGlyph,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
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
}

/** One equal-width pane inside a split row. Sizes mirror a normal `TabRow`. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SplitCell(
    tab: ZenSpaces.ZenTab,
    modifier: Modifier = Modifier,
    onOpenUrl: (String, String?) -> Unit,
    onLongPress: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .rowPressFeedback(source)
            .combinedClickable(
                interactionSource = source,
                indication = ripple(color = MaterialTheme.colorScheme.onSurface),
                onClick = { onOpenUrl(tab.url, tab.displayTitle) },
                onLongClick = onLongPress,
            ),
    ) {
        ZenTabIcon(tab = tab, size = 28.dp)

        Spacer(Modifier.width(12.dp))

        FadeOutTitle(
            text = displayTitle(tab),
            modifier = Modifier.weight(1f),
        )
    }
}

/** Single-line title truncated with an ellipsis when it overflows, exactly
 *  like a regular `TabRow`. */
@Composable
private fun FadeOutTitle(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        fontWeight = FontWeight.Normal,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** Small two-pane glyph used for the "unsplit" action. */
private val SplitRowGlyph: ImageVector
    get() = ImageVector.Builder(
        name = "SplitRowGlyph",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        // Left pane
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f) {
            moveTo(4f, 7f)
            lineTo(11f, 7f)
            lineTo(11f, 17f)
            lineTo(4f, 17f)
            close()
        }
        // Right pane
        path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f) {
            moveTo(13f, 7f)
            lineTo(20f, 7f)
            lineTo(20f, 17f)
            lineTo(13f, 17f)
            close()
        }
    }.build()

/**
 * Native Material 3 Tab Row.
 * Interactive row with favicon, title, and long-press delete menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TabRow(
    tab: ZenSpaces.ZenTab,
    deletable: Boolean,
    modifier: Modifier = Modifier,
    deleting: Boolean = false,
    /** Normal (unpinned) tabs never carry a `folderId`, so they rename but do not move. */
    isNormalTab: Boolean = false,
    /** Null when the tab sits at the space root. Marked in the picker and not written. */
    currentFolderId: String? = null,
    spaceName: String = "",
    moveFolders: List<PinDestinationModel.FolderEntry> = emptyList(),
    onDelete: () -> Unit = {},
    onRename: (String) -> Unit = {},
    onMove: (String?) -> Unit = {},
    /** Pins a normal tab to its space root. Only offered when [isNormalTab]. */
    onPin: () -> Unit = {},
    onOpenUrl: ((String, String?) -> Unit)? = null,
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    val deleteText = stringResource(R.string.tabs_delete)
    val renameText = stringResource(R.string.tabs_rename)
    val moveText = stringResource(R.string.tabs_move)
    val pinText = stringResource(R.string.tabs_pin)
    val shareText = stringResource(R.string.browser_share)
    val offersShare = SendToDeviceMenu.isWebAddress(tab.url)
    val titleText = displayTitle(tab)
    val folderFallback = stringResource(R.string.tabs_folder)
    val rootFallback = stringResource(R.string.share_workspace)
    val moveDestinations = TabMove.destinations(spaceName, moveFolders, currentFolderId)
    val offersMove = TabMove.offersMove(renames = true, isNormalTab = isNormalTab) &&
        moveDestinations.any { !it.isCurrent }
    val source = remember { MutableInteractionSource() }

    Surface(
        color = Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .rowPressFeedback(source)
            .fillMaxWidth()
            .heldRowMark(menuOpen)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                interactionSource = source,
                indication = ripple(color = MaterialTheme.colorScheme.onSurface),
                onClick = {
                    if (onOpenUrl != null) {
                        onOpenUrl(tab.url, tab.displayTitle)
                    } else {
                        openURLExternally(context, tab.url)
                    }
                },
                onLongClick = { menuOpen = true },
            )
            .semantics {
                customActions = buildList {
                    if (TabPin.offersPin(isNormalTab)) add(CustomAccessibilityAction(pinText) { onPin(); true })
                    add(CustomAccessibilityAction(renameText) { showRename = true; true })
                    if (offersMove) add(CustomAccessibilityAction(moveText) { showMove = true; true })
                    if (offersShare) {
                        add(CustomAccessibilityAction(shareText) { shareUrl(context, tab.url, tab.displayTitle); true })
                    }
                    if (deletable) add(CustomAccessibilityAction(deleteText) { onDelete(); true })
                }
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                // Horizontal inset comes from the caller (20dp), matching the
                // space header; no extra internal padding.
                .padding(vertical = 9.dp),
        ) {
            ZenTabIcon(tab = tab, size = 28.dp)

            Spacer(Modifier.width(12.dp))

            Text(
                text = titleText,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = rowTitleMaxLines(),
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (deleting) {
                ZenLoadingIndicator(modifier = Modifier.size(16.dp))
            }
        }

        ZenMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            positionProvider = rememberAnchoredMenuPositionProvider(),
        ) {
            val offersPin = TabPin.offersPin(isNormalTab)
            val itemCount = (if (offersPin) 1 else 0) + 1 +
                (if (offersMove) 1 else 0) + (if (offersShare) 1 else 0) + (if (deletable) 1 else 0)
            ZenMenuGroup(index = 0, count = 1) {
                var itemIndex = 0
                if (offersPin) {
                    ZenMenuItem(
                        text = {
                            Text(
                                pinText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.PushPin,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onPin()
                        },
                        index = itemIndex++,
                        count = itemCount,
                    )
                }
                ZenMenuItem(
                    text = {
                        Text(
                            renameText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        showRename = true
                    },
                    index = itemIndex++,
                    count = itemCount,
                )
                if (offersMove) {
                    ZenMenuItem(
                        text = {
                            Text(
                                moveText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.DriveFileMove,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuOpen = false
                            showMove = true
                        },
                        index = itemIndex++,
                        count = itemCount,
                    )
                }
                if (offersShare) {
                    ZenMenuItem(
                        text = {
                            Text(
                                shareText,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuOpen = false
                            shareUrl(context, tab.url, tab.displayTitle)
                        },
                        index = itemIndex++,
                        count = itemCount,
                    )
                }
                if (deletable) {
                    ZenMenuItem(
                        text = {
                            Text(
                                deleteText,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                        index = itemIndex,
                        count = itemCount,
                        colors = zenMenuItemColors(
                            textColor = MaterialTheme.colorScheme.error,
                            iconColor = MaterialTheme.colorScheme.error,
                        ),
                    )
                }
            }
        }
    }

    if (showRename) {
        RenameTabDialog(
            tab = tab,
            onDismiss = { showRename = false },
            onConfirm = { value ->
                showRename = false
                onRename(value)
            },
        )
    }

    if (showMove) {
        MoveTabDialog(
            destinations = moveDestinations,
            currentFolderId = currentFolderId,
            folderFallback = folderFallback,
            rootFallback = rootFallback,
            onDismiss = { showMove = false },
            onConfirm = { folderId ->
                showMove = false
                if (TabMove.shouldWrite(currentFolderId, folderId)) onMove(folderId)
            },
        )
    }
}

@Composable
internal fun RenameTabDialog(
    tab: ZenSpaces.ZenTab,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by remember { mutableStateOf(renameSeed(tab)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tabs_rename_title)) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(stringResource(R.string.tabs_rename_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(draft) },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.tabs_rename))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun MoveTabDialog(
    destinations: List<TabMove.Destination>,
    currentFolderId: String?,
    folderFallback: String,
    rootFallback: String,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    var selected by remember { mutableStateOf(TabMove.normalize(currentFolderId)) }
    val canConfirm = TabMove.shouldWrite(currentFolderId, selected)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tabs_move_title)) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                for (destination in destinations) {
                    val trimmed = destination.name.trim()
                    val name = when {
                        trimmed.isNotEmpty() -> trimmed
                        destination.folderId == null -> rootFallback
                        else -> folderFallback
                    }
                    ListItem(
                        selected = TabMove.samePlace(selected, destination.folderId),
                        onClick = { selected = destination.folderId },
                        modifier = Modifier.padding(start = (destination.depth * 16).dp),
                        leadingContent = {
                            RadioButton(
                                selected = TabMove.samePlace(selected, destination.folderId),
                                onClick = null,
                            )
                        },
                        colors = zenSelectedListItemColors(),
                    ) {
                        Text(
                            text = name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = canConfirm,
                onClick = { if (canConfirm) onConfirm(TabMove.normalize(selected)) },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.tabs_move_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/**
 * The row whose menu is open stays marked: a rounded card 10dp wider than the
 * row on each side, the same mark a held bookmark row gets.
 */
@Composable
private fun Modifier.heldRowMark(shown: Boolean): Modifier {
    val ink = MaterialTheme.colorScheme.onSurface
    return drawBehind {
        if (shown) {
            val inset = 10.dp.toPx()
            val radius = 14.dp.toPx()
            drawRoundRect(
                color = ink.copy(alpha = 0.08f),
                topLeft = Offset(-inset, 0f),
                size = Size(size.width + 2 * inset, size.height),
                cornerRadius = CornerRadius(radius, radius),
            )
        }
    }
}
