package de.kjell.zencompanion.ui.screens

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropZone
import de.kjell.zencompanion.ui.bookmarks.BookmarkFolderEntry
import de.kjell.zencompanion.ui.bookmarks.BookmarkRow
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
import de.kjell.zencompanion.ui.bookmarks.BookmarksModel
import de.kjell.zencompanion.ui.bookmarks.BookmarksState
import de.kjell.zencompanion.ui.bookmarks.BookmarksUiState
import de.kjell.zencompanion.ui.bookmarks.bookmarksPageTitle
import de.kjell.zencompanion.ui.components.BookmarkSourceIcon
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.rememberAnchoredMenuPositionProvider
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.rowTitleMaxLines
import de.kjell.zencompanion.ui.theme.zenMenuItemColors
import de.kjell.zencompanion.ui.theme.zenSelectedListItemColors
import kotlinx.coroutines.delay

/** The page's side margin to a card; rows add [RowPadding] inside. */
private val SideMargin = 16.dp
private val RowPadding = 12.dp
/** How far each folder level steps in: its rows, and a nested card. */
private val LevelIndent = 14.dp
/** Air under a card's last row, so an outer card always reaches past the one inside it. */
private val CardBottom = 6.dp
private val OuterCardCorner = 18.dp
private val InnerCardCorner = 14.dp

private val RowHeight = 46.dp
private val RowCorner = 14.dp
private val IconSize = 24.dp
private val IconGap = 13.dp
/** The room an edit-mode delete button takes before a row's own content. */

/** How far a held finger travels before the hold becomes a drag. */
private val DragStartDistance = 10.dp
/** How long a finger rests on a closed folder before it opens under the drag. */
private const val HoverOpenMillis = 700L
/** The lifted row sits a touch smaller than the one it will take. */
private const val DraggedScale = 0.96f

/**
 * One bookmarks list: the app's own bookmarks ("Custom") or the Zen
 * (Firefox Sync) tree. A page of the spaces pager (before the first space)
 * per effective source, and also the sheet that shows Custom while there is
 * no pager.
 *
 * A native Material 3 list of favicon-and-title rows. An open folder becomes
 * a card holding its row and its contents; a folder open inside it is a card
 * inside that card, stepped in, so each level reads as its own layer. A long
 * press opens a row's actions; a long press and move picks the row up, shows
 * a translucent gap where it will land, and resting on a closed folder opens
 * it. The pencil icon shows delete buttons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookmarksPage(
    source: BookmarksSource,
    /** Two sources are on: the title names this one. */
    showsSourceInTitle: Boolean,
    /** Opens a bookmark in the mini-browser, exactly like a tab row. */
    onOpenUrl: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    /** Set when the page is opened on its own (a sheet): shows a close button. */
    onClose: (() -> Unit)? = null,
    /** The page is the one on screen: only then does it go to the network. */
    isActive: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember(context, source) { BookmarksState(context, scope, source) }
    val state by holder.state.collectAsState()
    LaunchedEffect(holder) { holder.start() }

    // The pager composes its neighbours too: read the source at once, but
    // refresh over the network only once this page is the one showing.
    val activeNow by rememberUpdatedState(isActive)
    LaunchedEffect(holder, isActive) {
        holder.setActive(isActive)
        if (isActive) holder.refresh()
    }

    // Coming back to the screen re-reads the source: the share sheet may
    // have written a bookmark meanwhile.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, holder) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && activeNow) holder.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showNewFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<BookmarkRow?>(null) }
    var moving by remember { mutableStateOf<BookmarkRow?>(null) }
    var deleting by remember { mutableStateOf<BookmarkRow?>(null) }

    val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
    val title = bookmarksPageTitle(source, showsSourceInTitle)

    // Drag and drop: the row in hand, the finger in root coordinates, and
    // where it would land. Row bounds come from layout, in root coordinates.
    val haptics = LocalHapticFeedback.current
    var draggedId by remember { mutableStateOf<String?>(null) }
    var heldId by remember { mutableStateOf<String?>(null) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    var dropTarget by remember { mutableStateOf<Pair<String, BookmarkDropZone>?>(null) }
    val rowBounds = remember { HashMap<String, Rect>() }
    var listOriginY by remember { mutableFloatStateOf(0f) }

    fun updateTarget(y: Float) {
        val dragged = draggedId ?: return
        val rows = holder.state.value.rows
        val hit = rows.firstOrNull { row -> rowBounds[row.id]?.let { y >= it.top && y < it.bottom } == true }
        if (hit == null) {
            dropTarget = null
            return
        }
        val bounds = rowBounds.getValue(hit.id)
        val zone = BookmarksModel.dropZone(hit.kind, ((y - bounds.top) / bounds.height).coerceIn(0f, 1f))
        val next = if (holder.dropPlacement(dragged, hit, zone) != null) hit.id to zone else null
        if (next != dropTarget && next?.second == BookmarkDropZone.INTO) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
        dropTarget = next
    }

    // Resting on a closed folder opens it, so the row can go deeper. The
    // effect restarts whenever the target moves, so a different row never
    // opens after the finger has left this one.
    LaunchedEffect(dropTarget, draggedId) {
        val target = dropTarget ?: return@LaunchedEffect
        if (target.second != BookmarkDropZone.INTO) return@LaunchedEffect
        val row = holder.state.value.rows.firstOrNull { it.id == target.first } ?: return@LaunchedEffect
        if (row.kind != BookmarkRowKind.FOLDER || row.expanded) return@LaunchedEffect
        delay(HoverOpenMillis)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        holder.toggleExpanded(row.id)
    }

    Column(modifier.fillMaxSize()) {
        BookmarksHeader(
            title = title,
            source = source,
            canAddFolders = state.canAddFolders,
            onNewFolder = { showNewFolder = true },
            onClose = onClose,
        )

        state.errorRes?.let { errorRes ->
            Text(
                text = stringResource(errorRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SideMargin)
                    .padding(bottom = 8.dp),
            )
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .onGloballyPositioned { listOriginY = it.positionInRoot().y },
        ) {
            androidx.compose.material3.pulltorefresh.PullToRefreshBox(
                isRefreshing = state.loading,
                onRefresh = { holder.refresh() },
                modifier = Modifier.fillMaxSize(),
            ) {
                if (state.rows.isEmpty()) {
                    if (state.loading) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            de.kjell.zencompanion.ui.theme.ZenLoadingIndicator()
                        }
                    } else {
                        // A scrollable, not a fixed Box: Material3's
                        // pull-to-refresh drives itself through nested-scroll
                        // events, so the empty state must scroll too.
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                                BookmarksEmptyState()
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(
                                state = rememberScrollState(),
                                enabled = draggedId == null,
                            )
                            .padding(horizontal = SideMargin)
                            .padding(top = 2.dp),
                    ) {
                        BookmarkNodes(
                            nodes = state.tree,
                            rowsById = remember(state.rows) { state.rows.associateBy { it.id } },
                            state = state,
                            folderFallback = folderFallback,
                            level = 0,
                            draggedId = draggedId,
                            heldId = heldId,
                            dropTarget = dropTarget,
                            onPositioned = { id, bounds -> rowBounds[id] = bounds },
                            onTap = { row ->
                                when (row.kind) {
                                    BookmarkRowKind.FOLDER -> holder.toggleExpanded(row.id)
                                    BookmarkRowKind.BOOKMARK -> onOpenUrl(
                                        row.url.orEmpty(),
                                        row.title.ifBlank { null },
                                    )
                                    else -> Unit
                                }
                            },
                            onOpen = { onOpenUrl(it.url.orEmpty(), it.title.ifBlank { null }) },
                            onRename = { renaming = it },
                            onMove = { moving = it },
                            onDelete = {
                                if (it.kind == BookmarkRowKind.FOLDER) deleting = it else holder.delete(it)
                            },
                            onHeldStart = { heldId = it.id },
                            onHeldEnd = { heldId = null },
                            onDragStart = { row, y ->
                                draggedId = row.id
                                heldId = null
                                fingerY = y
                                updateTarget(y)
                            },
                            onDrag = { y ->
                                fingerY = y
                                updateTarget(y)
                            },
                            onDragEnd = {
                                val dragged = holder.state.value.rows.firstOrNull { it.id == draggedId }
                                val drop = dropTarget
                                val targetRow = drop?.let { (id, _) ->
                                    holder.state.value.rows.firstOrNull { it.id == id }
                                }
                                if (dragged != null && drop != null && targetRow != null) {
                                    holder.dropPlacement(dragged.id, targetRow, drop.second)?.let { placement ->
                                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                        holder.move(dragged, placement.parentId, placement.index)
                                    }
                                }
                                draggedId = null
                                dropTarget = null
                            },
                            onDragCancel = {
                                draggedId = null
                                dropTarget = null
                            },
                        )
                        Spacer(Modifier.height(16.dp))
                    }
                }
            }

            // The row in hand follows the finger over the list.
            val dragged = draggedId?.let { id -> state.rows.firstOrNull { it.id == id } }
            if (dragged != null) {
                val height = rowBounds[dragged.id]?.height ?: 0f
                FloatingBookmarkRow(
                    row = dragged,
                    folderFallback = folderFallback,
                    modifier = Modifier.offset {
                        IntOffset(0, (fingerY - listOriginY - height / 2f).toInt())
                    },
                )
            }
        }
    }

    if (showNewFolder) {
        BookmarkNameDialog(
            title = stringResource(R.string.bookmarks_new_folder_title),
            confirmLabel = stringResource(R.string.bookmarks_new_folder_create),
            initial = "",
            placeholder = stringResource(R.string.bookmarks_new_folder_placeholder),
            onDismiss = { showNewFolder = false },
            onConfirm = { name ->
                showNewFolder = false
                holder.addFolder(name)
            },
        )
    }

    renaming?.let { row ->
        BookmarkNameDialog(
            title = stringResource(
                if (row.kind == BookmarkRowKind.FOLDER) {
                    R.string.bookmarks_rename_folder_title
                } else {
                    R.string.bookmarks_rename_bookmark_title
                },
            ),
            confirmLabel = stringResource(R.string.bookmarks_rename),
            initial = row.title,
            placeholder = stringResource(R.string.bookmarks_rename_placeholder),
            onDismiss = { renaming = null },
            onConfirm = { name ->
                renaming = null
                holder.rename(row, name)
            },
            focusOnOpen = true,
        )
    }

    moving?.let { row ->
        BookmarkMoveDialog(
            destinations = holder.moveDestinations(row, title, folderFallback),
            currentFolderId = row.parentId,
            onDismiss = { moving = null },
            onConfirm = { folderId ->
                moving = null
                holder.move(row, folderId)
            },
        )
    }

    deleting?.let { row ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.bookmarks_delete_folder_title)) },
            text = { Text(stringResource(R.string.bookmarks_delete_folder_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        holder.delete(row)
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        text = stringResource(R.string.bookmarks_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun BookmarksHeader(
    title: String,
    source: BookmarksSource,
    canAddFolders: Boolean,
    onNewFolder: () -> Unit,
    onClose: (() -> Unit)?,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val colors = LocalZenColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = SideMargin, end = 8.dp)
            .padding(top = 10.dp, bottom = 14.dp),
    ) {
        BookmarkSourceIcon(source = source, size = 24.dp, tint = ink)
        Spacer(Modifier.width(IconGap + 1.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = ink,
            maxLines = rowTitleMaxLines(),
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        if (canAddFolders) {
            FilledTonalIconButton(
                onClick = onNewFolder,
                // A toolbar's 48dp, not the 40dp default.
                modifier = Modifier.size(48.dp),
                shapes = IconButtonDefaults.shapes(),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = colors.lift,
                    contentColor = ink,
                ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.CreateNewFolder,
                    contentDescription = stringResource(R.string.bookmarks_new_folder),
                )
            }
        }
        if (onClose != null) {
            FilledTonalIconButton(
                onClick = onClose,
                modifier = Modifier.size(48.dp),
                shapes = IconButtonDefaults.shapes(),
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = colors.lift,
                    contentColor = ink,
                ),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.common_done),
                )
            }
        }
    }
}

@Composable
private fun BookmarksEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = SideMargin),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.bookmarks_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.bookmarks_empty_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * One level of the tree. An open folder becomes a card holding its row and
 * its contents; everything else is a row with its drop gaps.
 */
@Composable
private fun BookmarkNodes(
    nodes: List<BookmarkNode>,
    rowsById: Map<String, BookmarkRow>,
    state: BookmarksUiState,
    folderFallback: String,
    level: Int,
    draggedId: String?,
    heldId: String?,
    dropTarget: Pair<String, BookmarkDropZone>?,
    onPositioned: (String, Rect) -> Unit,
    onTap: (BookmarkRow) -> Unit,
    onOpen: (BookmarkRow) -> Unit,
    onRename: (BookmarkRow) -> Unit,
    onMove: (BookmarkRow) -> Unit,
    onDelete: (BookmarkRow) -> Unit,
    onHeldStart: (BookmarkRow) -> Unit,
    onHeldEnd: () -> Unit,
    onDragStart: (BookmarkRow, Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    Column {
        nodes.forEach { node ->
            val row = rowsById[node.id] ?: return@forEach
            if (row.kind == BookmarkRowKind.SEPARATOR) {
                SeparatorRow(row.depth)
                return@forEach
            }
            val open = row.kind == BookmarkRowKind.FOLDER && row.expanded
            if (open) {
                FolderCard(level = level) {
                    BookmarkRowWithGaps(
                        row = row,
                        level = level,
                        state = state,
                        folderFallback = folderFallback,
                        draggedId = draggedId,
                        heldId = heldId,
                        dropTarget = dropTarget,
                        onPositioned = onPositioned,
                        onTap = onTap,
                        onOpen = onOpen,
                        onRename = onRename,
                        onMove = onMove,
                        onDelete = onDelete,
                        onHeldStart = onHeldStart,
                        onHeldEnd = onHeldEnd,
                        onDragStart = onDragStart,
                        onDrag = onDrag,
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragCancel,
                    )
                    if (node.children.isEmpty()) {
                        EmptyFolderLine(row.depth + 1)
                    } else {
                        BookmarkNodes(
                            nodes = node.children,
                            rowsById = rowsById,
                            state = state,
                            folderFallback = folderFallback,
                            level = level + 1,
                            draggedId = draggedId,
                            heldId = heldId,
                            dropTarget = dropTarget,
                            onPositioned = onPositioned,
                            onTap = onTap,
                            onOpen = onOpen,
                            onRename = onRename,
                            onMove = onMove,
                            onDelete = onDelete,
                            onHeldStart = onHeldStart,
                            onHeldEnd = onHeldEnd,
                            onDragStart = onDragStart,
                            onDrag = onDrag,
                            onDragEnd = onDragEnd,
                            onDragCancel = onDragCancel,
                        )
                    }
                }
            } else {
                BookmarkRowWithGaps(
                    row = row,
                    level = level,
                    state = state,
                    folderFallback = folderFallback,
                    draggedId = draggedId,
                    heldId = heldId,
                    dropTarget = dropTarget,
                    onPositioned = onPositioned,
                    onTap = onTap,
                    onOpen = onOpen,
                    onRename = onRename,
                    onMove = onMove,
                    onDelete = onDelete,
                    onHeldStart = onHeldStart,
                    onHeldEnd = onHeldEnd,
                    onDragStart = onDragStart,
                    onDrag = onDrag,
                    onDragEnd = onDragEnd,
                    onDragCancel = onDragCancel,
                )
            }
        }
    }
}

/**
 * An open folder: a card around its own row and its contents. Nested cards
 * step in from the left and a little from the right, and each one keeps a
 * little room under its last row, so the outer card always reaches past the
 * card inside it.
 */
@Composable
private fun FolderCard(level: Int, content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalZenColors.current
    val fill = MaterialTheme.colorScheme.onSurface.copy(alpha = if (colors.isDark) 0.07f else 0.05f)
    Column(
        modifier = Modifier
            .padding(
                start = if (level == 0) 0.dp else LevelIndent,
                end = if (level == 0) 0.dp else 8.dp,
            )
            .padding(vertical = if (level == 0) 4.dp else 2.dp)
            .background(
                color = fill,
                shape = RoundedCornerShape(if (level == 0) OuterCardCorner else InnerCardCorner),
            )
            .padding(bottom = CardBottom),
        content = content,
    )
}

/** A row with the translucent gap above or below it while a drag would land there. */
@Composable
private fun BookmarkRowWithGaps(
    row: BookmarkRow,
    level: Int,
    state: BookmarksUiState,
    folderFallback: String,
    draggedId: String?,
    heldId: String?,
    dropTarget: Pair<String, BookmarkDropZone>?,
    onPositioned: (String, Rect) -> Unit,
    onTap: (BookmarkRow) -> Unit,
    onOpen: (BookmarkRow) -> Unit,
    onRename: (BookmarkRow) -> Unit,
    onMove: (BookmarkRow) -> Unit,
    onDelete: (BookmarkRow) -> Unit,
    onHeldStart: (BookmarkRow) -> Unit,
    onHeldEnd: () -> Unit,
    onDragStart: (BookmarkRow, Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val target = dropTarget?.takeIf { it.first == row.id }?.second
    // Below an open folder's own row is the slot of its first child.
    val afterDepth = row.depth + if (row.kind == BookmarkRowKind.FOLDER && row.expanded) 1 else 0
    if (target == BookmarkDropZone.BEFORE) DropGap(row.depth)
    BookmarkRowItem(
        row = row,
        state = state,
        folderFallback = folderFallback,
        isDragged = row.id == draggedId,
        isHeld = row.id == heldId,
        dropZone = target,
        onPositioned = { onPositioned(row.id, it) },
        onTap = { onTap(row) },
        onOpen = { onOpen(row) },
        onRename = { onRename(row) },
        onMove = { onMove(row) },
        onDelete = { onDelete(row) },
        onHeldStart = { onHeldStart(row) },
        onHeldEnd = onHeldEnd,
        onDragStart = { y -> onDragStart(row, y) },
        onDrag = onDrag,
        onDragEnd = onDragEnd,
        onDragCancel = onDragCancel,
    )
    if (target == BookmarkDropZone.AFTER) DropGap(afterDepth)
}

/** Where the dragged row would land: a half-transparent card, no outline, no text. */
@Composable
private fun DropGap(depth: Int) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(
                start = RowPadding + LevelIndent * depth,
                end = RowPadding,
            )
            .padding(vertical = 3.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(RowHeight - 6.dp)
                .background(
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
                    shape = RoundedCornerShape(RowCorner),
                ),
        )
    }
}

/** The line an open folder with nothing in it shows, inside its card. */
@Composable
private fun EmptyFolderLine(depth: Int) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(36.dp)
            .padding(start = RowPadding + IconSize + IconGap + LevelIndent * depth),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = stringResource(R.string.bookmarks_folder_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SeparatorRow(depth: Int) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(12.dp)
            .padding(start = RowPadding + LevelIndent * depth),
    )
}

/**
 * One row: icon, title, and for a folder the chevron that turns as it opens.
 * Long press opens the menu; long press and move picks the row up.
 */
@Composable
private fun BookmarkRowItem(
    row: BookmarkRow,
    state: BookmarksUiState,
    folderFallback: String,
    isDragged: Boolean,
    isHeld: Boolean,
    dropZone: BookmarkDropZone?,
    onPositioned: (Rect) -> Unit,
    onTap: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onHeldStart: () -> Unit,
    onHeldEnd: () -> Unit,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val interaction = remember { MutableInteractionSource() }
    var menuOpen by remember { mutableStateOf(false) }
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }

    val isBookmark = row.kind == BookmarkRowKind.BOOKMARK
    val isFolder = row.kind == BookmarkRowKind.FOLDER
    val canRename = state.canRename(row)
    val canMove = state.canMove(row)
    val canDelete = state.canDelete(row)
    val menuCount = (if (isBookmark) 2 else 0) +
        (if (canRename) 1 else 0) + (if (canMove) 1 else 0) + (if (canDelete) 1 else 0)

    val currentOnTap by rememberUpdatedState(onTap)
    val currentMenuCount by rememberUpdatedState(menuCount)
    val currentCanMove by rememberUpdatedState(canMove)
    val currentOnHeldStart by rememberUpdatedState(onHeldStart)
    val currentOnHeldEnd by rememberUpdatedState(onHeldEnd)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)

    val accent = MaterialTheme.colorScheme.primary
    val innk = MaterialTheme.colorScheme.onSurface
    val chevronTurn by animateFloatAsState(if (row.expanded) 90f else 0f, label = "folderChevron")
    val heldScale by animateFloatAsState(
        targetValue = if (isHeld) DraggedScale else 1f,
        animationSpec = spring(stiffness = 700f),
        label = "rowHoldScale",
    )
    val rowShape = RoundedCornerShape(RowCorner)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                coordinates[0] = it
                onPositioned(it.boundsInRoot())
            }
            .graphicsLayer {
                scaleX = heldScale
                scaleY = heldScale
            }
            .clip(rowShape)
            .drawBehind {
                if (dropZone == BookmarkDropZone.INTO) {
                    drawRect(color = accent.copy(alpha = 0.14f))
                } else if (menuOpen) {
                    // The row the open menu belongs to stays marked, in the
                    // row's rounded shape (the clip above).
                    drawRect(color = innk.copy(alpha = 0.08f))
                }
            }
            .indication(interaction, ripple(color = innk))
            .alpha(if (isDragged) 0.35f else 1f)
            .pointerInput(row.id) {
                val dragStart = with(density) { DragStartDistance.toPx() }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val press = PressInteraction.Press(down.position)
                    interaction.tryEmit(press)
                    val held = awaitLongPressOrCancellation(down.id)
                    if (held == null) {
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        val tapped = up != null && up.changedToUp() && !up.isConsumed
                        interaction.tryEmit(
                            if (tapped) PressInteraction.Release(press) else PressInteraction.Cancel(press),
                        )
                        if (tapped) {
                            up?.consume()
                            // In edit mode only a folder still responds to a tap.
                            currentOnTap()
                        }
                        return@awaitEachGesture
                    }
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    currentOnHeldStart()
                    var travelled = Offset.Zero
                    var dragging = false
                    val finished = drag(held.id) { change ->
                        travelled += change.positionChange()
                        val rootY = coordinates[0]?.localToRoot(change.position)?.y
                        if (!dragging && currentCanMove &&
                            travelled.getDistance() > dragStart && rootY != null
                        ) {
                            dragging = true
                            interaction.tryEmit(PressInteraction.Cancel(press))
                            currentOnHeldEnd()
                            currentOnDragStart(rootY)
                        } else if (dragging && rootY != null) {
                            currentOnDrag(rootY)
                        }
                        change.consume()
                    }
                    if (dragging) {
                        if (finished) currentOnDragEnd() else currentOnDragCancel()
                    } else {
                        currentOnHeldEnd()
                        interaction.tryEmit(PressInteraction.Release(press))
                        if (finished && currentMenuCount > 0) menuOpen = true
                    }
                }
            }
            // The gesture above is raw pointer input: tell TalkBack
            // (and UI automation) that the row taps and long-presses.
            .semantics(mergeDescendants = true) {
                role = Role.Button
                onClick { currentOnTap(); true }
                if (menuCount > 0) onLongClick { menuOpen = true; true }
            },
    ) {
        BookmarkRowContent(
            row = row,
            folderFallback = folderFallback,
            chevronTurn = chevronTurn,
        )

        ZenMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            // Under the held row (or over it near the bottom), never on top
            // of it: the row stays visible while its menu is open.
            positionProvider = rememberAnchoredMenuPositionProvider(),
        ) {
            ZenMenuGroup(index = 0, count = 1) {
                var itemIndex = 0
                if (isBookmark) {
                    ZenMenuItem(
                        text = { Text(stringResource(R.string.bookmarks_open)) },
                        leadingIcon = { MenuIcon(Icons.AutoMirrored.Outlined.OpenInNew) },
                        onClick = {
                            menuOpen = false
                            onOpen()
                        },
                        index = itemIndex++,
                        count = menuCount,
                    )
                    ZenMenuItem(
                        text = { Text(stringResource(R.string.bookmarks_copy_link)) },
                        leadingIcon = { MenuIcon(Icons.Outlined.ContentCopy) },
                        onClick = {
                            menuOpen = false
                            copyBookmarkLink(context, row.url.orEmpty())
                        },
                        index = itemIndex++,
                        count = menuCount,
                    )
                }
                if (canRename) {
                    ZenMenuItem(
                        text = { Text(stringResource(R.string.bookmarks_rename)) },
                        leadingIcon = { MenuIcon(Icons.Outlined.Edit) },
                        onClick = {
                            menuOpen = false
                            onRename()
                        },
                        index = itemIndex++,
                        count = menuCount,
                    )
                }
                if (canMove) {
                    ZenMenuItem(
                        text = { Text(stringResource(R.string.bookmarks_move)) },
                        leadingIcon = { MenuIcon(Icons.Outlined.DriveFileMove) },
                        onClick = {
                            menuOpen = false
                            onMove()
                        },
                        index = itemIndex++,
                        count = menuCount,
                    )
                }
                if (canDelete) {
                    ZenMenuItem(
                        text = {
                            Text(
                                stringResource(R.string.bookmarks_delete),
                                color = MaterialTheme.colorScheme.error,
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
                        count = menuCount,
                        colors = zenMenuItemColors(
                            textColor = MaterialTheme.colorScheme.error,
                            iconColor = MaterialTheme.colorScheme.error,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun BookmarkRowContent(
    row: BookmarkRow,
    folderFallback: String,
    chevronTurn: Float,
    depth: Int = row.depth,
) {
    val isFolder = row.kind == BookmarkRowKind.FOLDER
    val title = row.title.trim().ifEmpty { if (isFolder) folderFallback else row.url.orEmpty() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight)
            .padding(
                start = RowPadding + LevelIndent * depth,
                end = RowPadding + 4.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookmarkRowIcon(row)
        Spacer(Modifier.width(IconGap))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (isFolder) FontWeight.SemiBold else FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isFolder) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronTurn),
            )
        }
    }
}

@Composable
private fun BookmarkRowIcon(row: BookmarkRow) {
    if (row.kind == BookmarkRowKind.FOLDER) {
        Image(
            painter = painterResource(R.drawable.ic_folder),
            contentDescription = null,
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSurfaceVariant),
            modifier = Modifier.size(IconSize),
        )
    } else {
        Favicon(
            urlString = row.url.orEmpty(),
            size = IconSize,
            // A site whose icon cannot be fetched keeps the row readable.
            fallback = {
                Icon(
                    imageVector = Icons.Outlined.Public,
                    contentDescription = null,
                    tint = LocalZenColors.current.ink.copy(alpha = 0.45f),
                    modifier = Modifier.size(14.dp),
                )
            },
        )
    }
}

/** The dragged row, lifted over the list under the finger. */
@Composable
private fun FloatingBookmarkRow(row: BookmarkRow, folderFallback: String, modifier: Modifier) {
    androidx.compose.material3.Surface(
        shape = RoundedCornerShape(RowCorner),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 10.dp,
        tonalElevation = 4.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .graphicsLayer {
                scaleX = DraggedScale
                scaleY = DraggedScale
            },
    ) {
        BookmarkRowContent(
            row = row,
            folderFallback = folderFallback,
            chevronTurn = 0f,
            depth = 0,
        )
    }
}

@Composable
private fun MenuIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
    )
}

/** The name sheet shared by "new folder" and "rename". */
@Composable
private fun BookmarkNameDialog(
    title: String,
    confirmLabel: String,
    initial: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    /** A rename opens ready to type: focused, with the whole name selected. */
    focusOnOpen: Boolean = false,
) {
    var draft by remember {
        mutableStateOf(
            TextFieldValue(
                text = initial,
                selection = TextRange(0, initial.length),
            ),
        )
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (focusOnOpen) focusRequester.requestFocus()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text(placeholder) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (focusOnOpen) Modifier.focusRequester(focusRequester) else Modifier),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(draft.text) },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/** Move a row: every place it may go, the current one selected. */
@Composable
private fun BookmarkMoveDialog(
    destinations: List<BookmarkFolderEntry>,
    currentFolderId: String?,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    var selected by remember { mutableStateOf(currentFolderId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.bookmarks_move_title)) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                for (destination in destinations) {
                    val isSelected = destination.id == selected
                    ListItem(
                        selected = isSelected,
                        onClick = { selected = destination.id },
                        modifier = Modifier.padding(start = (destination.depth * 16).dp),
                        leadingContent = {
                            RadioButton(selected = isSelected, onClick = null)
                        },
                        colors = zenSelectedListItemColors(),
                    ) {
                        Text(
                            text = destination.name,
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
                enabled = selected != currentFolderId && destinations.any { it.id == selected },
                onClick = { onConfirm(selected) },
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.bookmarks_move_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

private fun copyBookmarkLink(context: Context, url: String) {
    if (url.isBlank()) return
    copyLink(context, url)
}
