package de.kjell.zencompanion.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.ClosedPage
import de.kjell.zencompanion.ui.sheets.SheetContentTopSpacing
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenType

/** The sheet's two views: this phone's closed tabs, and its history behind them. */
private const val CLOSED_VIEW = 0
private const val HISTORY_VIEW = 1

/**
 * The browser's archive, this phone's own: the pages it closed, grouped by
 * day, and the pages it opened behind a "…" menu.
 *
 * Closing tabs is what the sheet is for, so they own the first screen. The
 * history is a sub-view of the same sheet, with the back arrow and the system
 * Back returning here before the sheet itself closes.
 *
 * The synced Zen archive is hidden for now — no switch and no page of its own;
 * its content still lives in [de.kjell.zencompanion.ui.sheets.SyncedActivityContent]
 * and can come back into this sheet.
 */
@Composable
internal fun BrowserArchiveSheet(
    signedIn: Boolean,
    /** The Zen archive's content; kept for when the archive returns to this sheet. */
    zenArchive: (@Composable (onOpenUrl: (String) -> Unit) -> Unit)? = null,
    onOpenUrl: (String) -> Unit,
    /** A page from "Closed Tabs", reopened as a page of its own. */
    onOpenClosed: (ClosedPage) -> Unit,
    onClose: () -> Unit,
) {
    val zen = LocalZenColors.current
    var view by rememberSaveable { mutableIntStateOf(CLOSED_VIEW) }
    var menuOpen by remember { mutableStateOf(false) }
    val showsHistory = view == HISTORY_VIEW

    // The sheet's own fill is the grouped ground: its shape stays the sheet's
    // (rounded, inset like Settings), instead of a plain rectangle painted
    // inside it.
    ZenSheet(onDismiss = onClose, skipPartiallyExpanded = true, containerColor = zen.grouped) {
        // Inside the sheet's content: the modal sheet's dialog owns Back at the
        // window level, so a handler composed outside it never sees the press.
        BackHandler(enabled = showsHistory) { view = CLOSED_VIEW }
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = if (showsHistory) 8.dp else 20.dp,
                        end = 8.dp,
                        top = SheetContentTopSpacing,
                        bottom = 4.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (showsHistory) {
                    IconButton(
                        onClick = { view = CLOSED_VIEW },
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = zen.ink,
                        )
                    }
                }
                // The bar keeps the sheet's own name on both views; the page
                // heading below the bar says which page is showing, the way the
                // iOS sheet keeps "Archive" above its "Closed Tabs" title.
                Text(
                    text = stringResource(R.string.archive_title),
                    style = ZenType.rounded(20, FontWeight.SemiBold),
                    color = zen.ink,
                    modifier = Modifier.weight(1f),
                )
                // History is a step away, never on the first screen: it would
                // push the closed tabs down for something opened less often.
                if (!showsHistory) {
                    Box {
                        IconButton(
                            onClick = { menuOpen = true },
                            shapes = IconButtonDefaults.shapes(),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MoreVert,
                                contentDescription = stringResource(R.string.browser_more),
                                tint = zen.ink,
                            )
                        }
                        ZenMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                        ) {
                            ZenMenuGroup(index = 0, count = 1) {
                                ZenMenuItem(
                                    text = { Text(stringResource(R.string.archive_history)) },
                                    onClick = {
                                        menuOpen = false
                                        view = HISTORY_VIEW
                                    },
                                    index = 0,
                                    count = 1,
                                    leadingIcon = {
                                        Icon(Icons.Outlined.History, contentDescription = null)
                                    },
                                )
                            }
                        }
                    }
                }
                IconButton(
                    onClick = onClose,
                    shapes = IconButtonDefaults.shapes(),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.common_done),
                        tint = zen.ink,
                    )
                }
            }

            // Taken out for now: the "This phone"/"Zen" switch and the synced
            // archive page behind it; this sheet is this phone's alone.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (showsHistory) {
                    BrowserHistoryContent(onOpen = onOpenUrl)
                } else {
                    ClosedTabsContent(onOpen = onOpenClosed)
                }
            }
        }
    }
}
