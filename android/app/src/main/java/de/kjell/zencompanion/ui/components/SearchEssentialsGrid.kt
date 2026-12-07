package de.kjell.zencompanion.ui.components

import androidx.compose.ui.text.font.FontWeight
import de.kjell.zencompanion.ui.theme.ZenType
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.SearchEssential
import de.kjell.zencompanion.data.SearchEssentialsStore
import de.kjell.zencompanion.ui.theme.LocalZenColors

/**
 * The essentials as tiles: at most five on a row, rows as even as they can be
 * ([SearchEssentialsStore.columnCount]). Used in the search layer and, with
 * the add tile, on the settings page. Same layout as iOS's
 * `SearchEssentialsGrid`; the long-press menu is a native `DropdownMenu`.
 */
@Composable
fun SearchEssentialsGrid(
    essentials: List<SearchEssential>,
    modifier: Modifier = Modifier,
    tileHeight: Dp = 50.dp,
    spacing: Dp = 8.dp,
    /** Draws a dashed "+" tile after the essentials (settings page only). */
    showsAddTile: Boolean = false,
    onOpen: (SearchEssential) -> Unit = {},
    onAdd: () -> Unit = {},
    /** Long-press actions for a custom tile. Null leaves the tile without one. */
    onRemove: ((SearchEssential) -> Unit)? = null,
    onRename: ((SearchEssential) -> Unit)? = null,
    onMove: ((SearchEssential, Int) -> Unit)? = null,
) {
    val cells: List<SearchEssential?> = essentials + if (showsAddTile) listOf(null) else emptyList()
    val columns = SearchEssentialsStore.columnCount(cells.size)
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
        for (row in cells.chunked(columns)) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                for (cell in row) {
                    Box(Modifier.weight(1f)) {
                        if (cell == null) {
                            AddTile(tileHeight, onAdd)
                        } else {
                            EssentialTile(
                                essential = cell,
                                height = tileHeight,
                                isFirst = essentials.firstOrNull()?.id == cell.id,
                                isLast = essentials.lastOrNull()?.id == cell.id,
                                onOpen = { onOpen(cell) },
                                onRemove = onRemove?.let { { it(cell) } },
                                onRename = onRename?.let { { it(cell) } },
                                onMove = onMove?.let { move -> { offset: Int -> move(cell, offset) } },
                            )
                        }
                    }
                }
                // A short last row keeps the columns of the rows above.
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private val TileShape = RoundedCornerShape(16.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EssentialTile(
    essential: SearchEssential,
    height: Dp,
    isFirst: Boolean,
    isLast: Boolean,
    onOpen: () -> Unit,
    onRemove: (() -> Unit)?,
    onRename: (() -> Unit)?,
    onMove: ((Int) -> Unit)?,
) {
    val zen = LocalZenColors.current
    var menuOpen by remember { mutableStateOf(false) }
    val hasMenu = essential.isCustom && (onRemove != null || onRename != null || onMove != null)
    Box {
        Surface(
            shape = TileShape,
            color = zen.ink.copy(alpha = if (zen.isDark) 0.10f else 0.06f),
            modifier = Modifier
                .fillMaxWidth()
                .height(height)
                .clip(TileShape)
                .combinedClickable(
                    onClick = onOpen,
                    onLongClick = if (hasMenu) {
                        { menuOpen = true }
                    } else {
                        null
                    },
                )
                .semantics { contentDescription = essential.title },
        ) {
            Box(contentAlignment = Alignment.Center) {
                val tab = essential.tab
                if (tab != null) {
                    ZenTabIcon(tab = tab, size = 22.dp)
                } else {
                    // A custom essential resolves its favicon from the
                    // address; without one, its first letter says what it is.
                    Favicon(
                        urlString = essential.url,
                        size = 22.dp,
                        fallback = {
                            Text(
                                text = essential.initial,
                                style = ZenType.rounded(13, FontWeight.SemiBold),
                                color = LocalZenColors.current.ink.copy(alpha = 0.55f),
                            )
                        },
                    )
                }
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (onRename != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tabs_rename)) },
                    leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                    onClick = {
                        menuOpen = false
                        onRename()
                    },
                )
            }
            if (onMove != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.essentials_move_left)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null) },
                    enabled = !isFirst,
                    onClick = {
                        menuOpen = false
                        onMove(-1)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.essentials_move_right)) },
                    leadingIcon = { Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null) },
                    enabled = !isLast,
                    onClick = {
                        menuOpen = false
                        onMove(1)
                    },
                )
            }
            if (onRemove != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.essentials_remove)) },
                    leadingIcon = {
                        Icon(Icons.Outlined.RemoveCircleOutline, contentDescription = null)
                    },
                    onClick = {
                        menuOpen = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
private fun AddTile(height: Dp, onAdd: () -> Unit) {
    val zen = LocalZenColors.current
    val dash = zen.ink.copy(alpha = 0.22f)
    val label = stringResource(R.string.essentials_add)
    Surface(
        onClick = onAdd,
        shape = TileShape,
        color = androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .drawBehind {
                val stroke = 1.dp.toPx()
                drawRoundRect(
                    color = dash,
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))),
                )
            }
            .semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                Icons.Outlined.Add,
                contentDescription = null,
                tint = zen.ink.copy(alpha = 0.5f),
            )
        }
    }
}
