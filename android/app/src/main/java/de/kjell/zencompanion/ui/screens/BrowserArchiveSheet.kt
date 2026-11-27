package de.kjell.zencompanion.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.sheets.SheetContentTopSpacing
import de.kjell.zencompanion.ui.sheets.SyncedActivityContent
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenType

/** The two pages of the history sheet: this phone's history, and the archive. */
private const val PHONE_PAGE = 0
private const val ZEN_PAGE = 1

/**
 * The history sheet: one page for the pages opened on this phone, one for the
 * synced archive. The switch sits under the title; signed out there is only
 * the phone's own history, without it.
 *
 * The archive's content belongs to the account, so it is handed in already
 * built (see [SyncedActivityContent]); this sheet only shows it.
 */
@Composable
internal fun BrowserArchiveSheet(
    signedIn: Boolean,
    /** The Zen archive's content; nil signed out, or where there is no archive. */
    zenArchive: (@Composable (onOpenUrl: (String) -> Unit) -> Unit)? = null,
    onOpenUrl: (String) -> Unit,
    onClose: () -> Unit,
) {
    val zen = LocalZenColors.current
    var page by rememberSaveable { mutableIntStateOf(PHONE_PAGE) }
    val archive = zenArchive?.takeIf { signedIn }
    val showsSwitch = archive != null
    // Signed out, or without an archive, the phone's history is all there is.
    val showsZen = showsSwitch && page == ZEN_PAGE

    ZenSheet(onDismiss = onClose, skipPartiallyExpanded = true) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(zen.background),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = SheetContentTopSpacing, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.history_title),
                    style = ZenType.rounded(20, FontWeight.SemiBold),
                    color = zen.ink,
                    modifier = Modifier.weight(1f),
                )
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

            if (showsSwitch) {
                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 4.dp),
                ) {
                    val colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = zen.ink,
                        activeContentColor = zen.paper,
                        inactiveContainerColor = zen.lift,
                        inactiveContentColor = zen.ink,
                        activeBorderColor = Color.Transparent,
                        inactiveBorderColor = Color.Transparent,
                    )
                    SegmentedButton(
                        selected = !showsZen,
                        onClick = { page = PHONE_PAGE },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        colors = colors,
                        icon = {},
                    ) {
                        Text(
                            text = stringResource(R.string.history_this_phone),
                            style = ZenType.rounded(14, FontWeight.SemiBold),
                        )
                    }
                    SegmentedButton(
                        selected = showsZen,
                        onClick = { page = ZEN_PAGE },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        colors = colors,
                        icon = {},
                    ) {
                        Text(
                            text = stringResource(R.string.history_zen),
                            style = ZenType.rounded(14, FontWeight.SemiBold),
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val archivePage = archive.takeIf { showsZen }
                if (archivePage != null) {
                    // The archive's content opens its links the way a history
                    // entry does: the sheet closes and the page opens.
                    archivePage { url -> onOpenUrl(url) }
                } else {
                    BrowserHistoryContent(onOpen = onOpenUrl)
                }
            }
        }
    }
}
