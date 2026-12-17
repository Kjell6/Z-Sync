package de.kjell.zencompanion.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.EssentialsColumns
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.essentialRimBorder
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.rememberTilePress
import de.kjell.zencompanion.ui.sendtab.SendToDeviceMenu
import de.kjell.zencompanion.webapp.shareUrl

/**
 * Native Material 3 Essentials Grid.
 * Displays pinned essential tabs in a responsive grid of Material 3 cards with native ripples.
 * Rows are built manually so a short final row stretches its tiles to fill
 * the width instead of leaving a gap on the right.
 */
@Composable
fun EssentialsGrid(
    tabs: List<ZenSpaces.ZenTab>,
    columns: EssentialsColumns = EssentialsColumns.AUTOMATIC,
    modifier: Modifier = Modifier,
    onOpenUrl: ((String, String?) -> Unit)? = null,
    onRenameTab: (String, String) -> Unit = { _, _ -> },
    /** Tile fill; the spaces pager hands in the lift of the swipe-blended space. */
    tileLift: Color = LocalZenColors.current.lift,
    /** Whether the tiles read as the dark style (white lift/rim). */
    tileDark: Boolean = LocalZenColors.current.isDark,
) {
    val columnCount = columns.columnCountFor(tabs.size)
    val rows = tabs.chunked(columnCount)

    Column(
        modifier = modifier.padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (row in rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (tab in row) {
                    Box(Modifier.weight(1f)) {
                        EssentialTile(
                            tab = tab,
                            onOpenUrl = onOpenUrl,
                            onRename = { label -> onRenameTab(tab.id, label) },
                            tileLift = tileLift,
                            tileDark = tileDark,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EssentialTile(
    tab: ZenSpaces.ZenTab,
    onOpenUrl: ((String, String?) -> Unit)? = null,
    onRename: (String) -> Unit = {},
    tileLift: Color = LocalZenColors.current.lift,
    tileDark: Boolean = LocalZenColors.current.isDark,
) {
    val context = LocalContext.current
    val label = tab.displayTitle
    val renameText = stringResource(R.string.tabs_rename)
    val shareText = stringResource(R.string.browser_share)
    val offersShare = SendToDeviceMenu.isWebAddress(tab.url)
    val menuCount = if (offersShare) 2 else 1
    var menuOpen by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    val source = remember { MutableInteractionSource() }
    val press = rememberTilePress(source, shape)

    Card(
        modifier = Modifier
            .then(press.modifier)
            .fillMaxWidth()
            .height(56.dp)
            .combinedClickable(
                interactionSource = source,
                indication = null,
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
                contentDescription = label
                customActions = buildList {
                    add(CustomAccessibilityAction(renameText) { showRename = true; true })
                    if (offersShare) {
                        add(CustomAccessibilityAction(shareText) { shareUrl(context, tab.url, tab.displayTitle); true })
                    }
                }
            },
        shape = press.shape,
        // The dense grid keeps iOS's lighter 7% rim, not the card's.
        border = essentialRimBorder(isDark = tileDark),
        colors = CardDefaults.cardColors(
            // Same lift color as the top-bar cards (iOS: Palette.lift) so all
            // tile backgrounds match across the screen. During a space swipe
            // the pager passes the lift of the blended backdrop, so the tiles
            // change polarity on the same frame the background crosses.
            containerColor = tileLift,
        ),
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            ZenTabIcon(tab = tab, size = 26.dp)
            ZenMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                ZenMenuGroup(index = 0, count = 1) {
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
                        index = 0,
                        count = menuCount,
                    )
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
                            index = 1,
                            count = menuCount,
                        )
                    }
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
}
