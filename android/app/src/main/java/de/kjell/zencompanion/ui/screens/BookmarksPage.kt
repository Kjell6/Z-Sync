package de.kjell.zencompanion.ui.screens

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.BookmarkBorder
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropZone
import de.kjell.zencompanion.ui.bookmarks.BookmarkFolderEntry
import de.kjell.zencompanion.ui.bookmarks.BookmarkRow
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKey
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
import de.kjell.zencompanion.ui.bookmarks.BookmarksModel
import de.kjell.zencompanion.ui.bookmarks.BookmarksState
import de.kjell.zencompanion.ui.bookmarks.BookmarksUiState
import de.kjell.zencompanion.ui.bookmarks.bookmarksPageTitle
import de.kjell.zencompanion.ui.components.BookmarkSourceIcon
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.components.ZenFolderSidebarIcon
import de.kjell.zencompanion.ui.motion.DampingFolderBody
import de.kjell.zencompanion.ui.motion.StiffnessFolderBody
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.rememberAnchoredMenuPositionProvider
import de.kjell.zencompanion.ui.theme.ZenEmptyState
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.rowTitleMaxLines
import de.kjell.zencompanion.util.Haptics
import de.kjell.zencompanion.ui.theme.zenMenuItemColors
import de.kjell.zencompanion.ui.theme.zenSelectedListItemColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** The page's side margin to a card; rows add [RowPadding] inside. */
private val SideMargin = 16.dp
private val RowPadding = 12.dp
/** How far each folder level steps in: its rows, and a nested card. */
private val LevelIndent = 14.dp
private val OuterCardCorner = 18.dp
private val InnerCardCorner = 14.dp
/** How far each nested card stays in from its parent card's right edge. */
private val CardTrailingStep = 8.dp
/** Air under a card's last row, so an outer card always reaches past the card inside it. */
private val CardBottom = 6.dp

/**
 * How far a card of [level] reaches above its folder's row; twice that is
 * left free under it, so the next card has room to reach up.
 */
private fun cardMargin(level: Int) = if (level == 0) 4.dp else 2.dp

private val RowHeight = 46.dp
private val RowCorner = 14.dp
private val IconSize = 24.dp
private val IconGap = 13.dp

/** How far a held finger travels before the hold becomes a drag. */
private val DragStartDistance = 10.dp
/** How long a finger rests on a closed folder before it opens under the drag. */
private const val HoverOpenMillis = 700L
/**
 * The spring a folder's rows open and close on, and the rows below move on:
 * the same one a folder in a space opens its body with.
 */
private fun <T> folderBodySpring() = spring<T>(
    dampingRatio = DampingFolderBody,
    stiffness = StiffnessFolderBody,
)

/** The lifted row sits a touch smaller than the one it will take. */
private const val DraggedScale = 0.96f
/** How close to the list's top or bottom edge a drag starts scrolling it. */
private val EdgeScrollZone = 72.dp
/** How far one auto-scroll step moves the list (about one 60 Hz frame apart). */
private val EdgeScrollStep = 6.dp

/**
 * One bookmarks list: the app's own bookmarks ("Custom") or the Zen
 * (Firefox Sync) tree. A page of the spaces pager (before the first space)
 * per effective source, and also the sheet that shows Custom while there is
 * no pager.
 *
 * A native Material 3 list of favicon-and-title rows. The tree is flattened
 * into one keyed lazy list, so only the rows around the viewport exist: an
 * open folder draws a card behind its whole run (from each row's own group
 * edges) and its contents step in by depth. A long press opens a row's
 * actions; a long press and move picks the row up, shows a translucent gap
 * where it will land, scrolling the list when the finger reaches an edge, and
 * resting on a closed folder opens it.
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
    var newFolderParentId by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<BookmarkRow?>(null) }
    var moving by remember { mutableStateOf<BookmarkRow?>(null) }
    var deleting by remember { mutableStateOf<BookmarkRow?>(null) }

    val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
    val title = bookmarksPageTitle(source, showsSourceInTitle)

    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current

    // Drag and drop: the row in hand, the finger in root coordinates, and
    // where it would land. Row bounds come from layout, in root coordinates,
    // and are the row's own extent: a drop gap is laid out outside them, so
    // showing a gap never changes the rect a drop is measured against.
    var draggedKey by remember { mutableStateOf<BookmarkRowKey?>(null) }
    var heldKey by remember { mutableStateOf<BookmarkRowKey?>(null) }
    var fingerY by remember { mutableFloatStateOf(0f) }
    var dropTarget by remember { mutableStateOf<Pair<BookmarkRowKey, BookmarkDropZone>?>(null) }
    val rowBounds = remember { HashMap<BookmarkRowKey, Rect>() }
    // Where an active drop gap is, so a finger on the gap keeps its target.
    val gapBounds = remember { HashMap<Pair<BookmarkRowKey, BookmarkDropZone>, Rect>() }
    var listOriginY by remember { mutableFloatStateOf(0f) }
    var listHeight by remember { mutableFloatStateOf(0f) }

    fun updateTarget(y: Float) {
        val dragged = draggedKey ?: return
        val rows = holder.state.value.rows
        val hit = rows.firstOrNull { row -> rowBounds[row.key]?.let { y >= it.top && y < it.bottom } == true }
        if (hit == null) {
            // A gap sits where a row's own extent would be, so the finger over
            // it is over no row: keep the target while it stays on the gap.
            val gap = dropTarget?.let { gapBounds[it] }
            if (gap != null && y >= gap.top && y < gap.bottom) return
            dropTarget = null
            return
        }
        val bounds = rowBounds.getValue(hit.key)
        val zone = BookmarksModel.dropZone(hit.kind, ((y - bounds.top) / bounds.height).coerceIn(0f, 1f))
        val next = if (holder.dropPlacement(dragged, hit, zone) != null) hit.key to zone else null
        if (next != dropTarget && next?.second == BookmarkDropZone.INTO) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
        dropTarget = next
    }

    // Resting on a closed folder opens it, so the row can go deeper. The
    // effect restarts whenever the target moves, so a different row never
    // opens after the finger has left this one.
    LaunchedEffect(dropTarget, draggedKey) {
        val target = dropTarget ?: return@LaunchedEffect
        if (target.second != BookmarkDropZone.INTO) return@LaunchedEffect
        val row = holder.state.value.rows.firstOrNull { it.key == target.first } ?: return@LaunchedEffect
        if (row.kind != BookmarkRowKind.FOLDER || row.expanded) return@LaunchedEffect
        delay(HoverOpenMillis)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        holder.toggleExpanded(row.id)
    }

    // A row more than a screen away can only be reached by scrolling while
    // the finger holds it near an edge; each step re-reads the drop target as
    // rows enter and leave the viewport.
    val edgeScrollDirection = when {
        draggedKey == null -> 0
        fingerY < listOriginY + with(density) { EdgeScrollZone.toPx() } -> -1
        fingerY > listOriginY + listHeight - with(density) { EdgeScrollZone.toPx() } -> 1
        else -> 0
    }
    LaunchedEffect(draggedKey, edgeScrollDirection) {
        val direction = edgeScrollDirection
        if (draggedKey == null || direction == 0) return@LaunchedEffect
        val step = with(density) { EdgeScrollStep.toPx() }
        while (isActive) {
            listState.scrollBy(direction * step)
            updateTarget(fingerY)
            delay(16)
        }
    }

    // A row can leave the tree while it is in hand (a refresh, or a write
    // from another page): its pointer gesture is cancelled without the end or
    // cancel callback, so the drag is cleared here. Otherwise the list would
    // stay locked and the floating row on screen with the edge scroll running.
    LaunchedEffect(draggedKey, state.rows) {
        val key = draggedKey ?: return@LaunchedEffect
        if (state.rows.none { it.key == key }) {
            draggedKey = null
            dropTarget = null
        }
    }

    Column(modifier.fillMaxSize()) {
        BookmarksHeader(
            title = title,
            source = source,
            canAddFolders = state.canAddFolders,
            onNewFolder = {
                newFolderParentId = null
                showNewFolder = true
            },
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
                .onGloballyPositioned {
                    listOriginY = it.positionInRoot().y
                    listHeight = it.size.height.toFloat()
                },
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
                        ZenEmptyState(
                            title = stringResource(R.string.bookmarks_empty_title),
                            message = stringResource(R.string.bookmarks_empty_detail),
                            icon = Icons.Outlined.BookmarkBorder,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = SideMargin,
                            end = SideMargin,
                            // Room for a top-level card, which reaches a
                            // little above its row, when the first folder is open.
                            top = 4.dp,
                            bottom = 16.dp,
                        ),
                        userScrollEnabled = draggedKey == null,
                    ) {
                        items(items = state.rows, key = { it.key.listKey }) { row ->
                            BookmarkListRow(
                                // Rows slide in and out of an opening folder
                                // and the ones below follow, like a folder in a space.
                                modifier = Modifier.animateItem(
                                    fadeInSpec = folderBodySpring(),
                                    placementSpec = folderBodySpring(),
                                    fadeOutSpec = folderBodySpring(),
                                ),
                                row = row,
                                state = state,
                                folderFallback = folderFallback,
                                isDragged = row.key == draggedKey,
                                isHeld = row.key == heldKey,
                                dropZone = dropTarget?.takeIf { it.first == row.key }?.second,
                                onPositioned = { bounds -> rowBounds[row.key] = bounds },
                                onPositionGone = { rowBounds.remove(row.key) },
                                onGapPositioned = { zone, bounds -> gapBounds[row.key to zone] = bounds },
                                onGapGone = { zone -> gapBounds.remove(row.key to zone) },
                                onTap = {
                                    when (row.kind) {
                                        BookmarkRowKind.FOLDER -> {
                                            Haptics.perform(context, Haptics.Kind.SELECTION)
                                            holder.toggleExpanded(row.id)
                                        }
                                        BookmarkRowKind.BOOKMARK -> onOpenUrl(
                                            row.url.orEmpty(),
                                            row.title.ifBlank { null },
                                        )
                                        else -> Unit
                                    }
                                },
                                onOpen = { onOpenUrl(row.url.orEmpty(), row.title.ifBlank { null }) },
                                onRename = { renaming = row },
                                onMove = { moving = row },
                                onDelete = {
                                    if (row.kind == BookmarkRowKind.FOLDER) deleting = row else holder.delete(row)
                                },
                                onNewSubfolder = {
                                    newFolderParentId = row.id
                                    showNewFolder = true
                                },
                                onHeldStart = { heldKey = row.key },
                                onHeldEnd = { heldKey = null },
                                onDragStart = { y ->
                                    draggedKey = row.key
                                    heldKey = null
                                    fingerY = y
                                    // A previous drag's gaps are stale rects.
                                    gapBounds.clear()
                                    updateTarget(y)
                                },
                                onDrag = { y ->
                                    fingerY = y
                                    updateTarget(y)
                                },
                                onDragEnd = {
                                    val dragged = draggedKey?.let { key ->
                                        holder.state.value.rows.firstOrNull { it.key == key }
                                    }
                                    val drop = dropTarget
                                    val targetRow = drop?.let { (key, _) ->
                                        holder.state.value.rows.firstOrNull { it.key == key }
                                    }
                                    if (dragged != null && drop != null && targetRow != null) {
                                        holder.dropPlacement(dragged.key, targetRow, drop.second)?.let { placement ->
                                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                            holder.move(
                                                dragged,
                                                placement.parentId,
                                                placement.index,
                                                placement.anchor,
                                            )
                                        }
                                    }
                                    draggedKey = null
                                    dropTarget = null
                                },
                                onDragCancel = {
                                    draggedKey = null
                                    dropTarget = null
                                },
                            )
                        }
                    }
                }
            }

            // The row in hand follows the finger over the list.
            val dragged = draggedKey?.let { key -> state.rows.firstOrNull { it.key == key } }
            if (dragged != null) {
                val height = rowBounds[dragged.key]?.height ?: 0f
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
            focusOnOpen = true,
            onDismiss = {
                showNewFolder = false
                newFolderParentId = null
            },
            onConfirm = { name ->
                val parentId = newFolderParentId
                showNewFolder = false
                newFolderParentId = null
                holder.addFolder(name, parentId)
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

/**
 * One flattened row of the list. An open folder's card is drawn behind the
 * whole run of its children from each row's [BookmarkRow.groups] edges, so a
 * lazy list can drop offscreen rows without losing the grouping.
 */
@Composable
private fun BookmarkListRow(
    modifier: Modifier = Modifier,
    row: BookmarkRow,
    state: BookmarksUiState,
    folderFallback: String,
    isDragged: Boolean,
    isHeld: Boolean,
    dropZone: BookmarkDropZone?,
    onPositioned: (Rect) -> Unit,
    onPositionGone: () -> Unit,
    onGapPositioned: (BookmarkDropZone, Rect) -> Unit,
    onGapGone: (BookmarkDropZone) -> Unit,
    onTap: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onNewSubfolder: () -> Unit,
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
    val focused by interaction.collectIsFocusedAsState()
    var menuOpen by remember { mutableStateOf(false) }
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // The lazy list disposes rows that scroll past the viewport. The row in
    // hand must stay composed while it is dragged, or auto-scrolling would
    // cancel the very gesture it is serving.
    val pinnable = LocalPinnableContainer.current

    val isBookmark = row.kind == BookmarkRowKind.BOOKMARK
    val isFolder = row.kind == BookmarkRowKind.FOLDER
    val isSeparator = row.kind == BookmarkRowKind.SEPARATOR
    val canRename = state.canRename(row)
    val canMove = state.canMove(row)
    val canDelete = state.canDelete(row)
    val canAddSubfolder = state.canAddFolders && isFolder
    val menuCount = (if (isBookmark) 2 else 0) +
        (if (canRename) 1 else 0) +
        (if (canAddSubfolder) 1 else 0) +
        (if (canMove) 1 else 0) + (if (canDelete) 1 else 0)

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
    val ink = MaterialTheme.colorScheme.onSurface
    val zenColors = LocalZenColors.current
    val groupFill = ink.copy(alpha = if (zenColors.isDark) 0.07f else 0.05f)
    val hairline = ink.copy(alpha = 0.10f)
    val heldScale by animateFloatAsState(
        targetValue = if (isHeld) DraggedScale else 1f,
        animationSpec = spring(stiffness = 700f),
        label = "rowHoldScale",
    )
    val rowShape = RoundedCornerShape(RowCorner)
    // Where the row's content starts and ends: the separator line and the
    // drop lines run between these.
    val innerInset = with(density) { (RowPadding + LevelIndent * row.depth).toPx() }
    val innerEndInset = with(density) { (RowPadding + CardTrailingStep * row.depth).toPx() }
    // The card the row sits on (its own while it is an open folder) bounds
    // its press, drop and focus highlight; a top-level row spans the list.
    val cardLevel = if (isFolder && row.expanded) row.depth else row.depth - 1
    val highlightStart = if (cardLevel < 0) 0.dp else LevelIndent * cardLevel
    val highlightEnd = if (cardLevel < 0) 0.dp else CardTrailingStep * cardLevel
    // Under a card's last row: its air, then room outside it, for every card
    // that ends here.
    val bottomPad = row.groups.foldIndexed(0.dp) { level, sum, edge ->
        if (edge.bottom) sum + CardBottom + cardMargin(level) * 2 else sum
    }
    val separatorLabel = stringResource(R.string.bookmarks_separator)

    DisposableEffect(row.key) {
        onDispose { onPositionGone() }
    }

    // A held row stays in composition even when the list scrolls it away.
    DisposableEffect(pinnable, isDragged) {
        val handle = if (isDragged) pinnable?.pin() else null
        onDispose { handle?.release() }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                coordinates[0] = it
            }
            .graphicsLayer {
                scaleX = heldScale
                scaleY = heldScale
            }
            .drawBehind {
                // Each card the row sits on, outermost first, rounded only at
                // its folder's row and its last row. A card reaches a little
                // above its folder's row, so the row stays put as it opens.
                var outside = 0.dp
                row.groups.forEachIndexed { level, edge ->
                    val radius = CornerRadius(
                        (if (level == 0) OuterCardCorner else InnerCardCorner).toPx(),
                    )
                    val square = CornerRadius.Zero
                    val top = if (edge.top) -cardMargin(level).toPx() else 0f
                    // Outer cards ending here sit below this one.
                    val bottom = if (edge.bottom) {
                        size.height - (outside + cardMargin(level) * 2).toPx()
                    } else {
                        size.height
                    }
                    if (edge.bottom) outside += CardBottom + cardMargin(level) * 2
                    val path = Path().apply {
                        addRoundRect(
                            RoundRect(
                                rect = Rect(
                                    (LevelIndent * level).toPx(),
                                    top,
                                    size.width - (CardTrailingStep * level).toPx(),
                                    bottom,
                                ),
                                topLeft = if (edge.top) radius else square,
                                topRight = if (edge.top) radius else square,
                                bottomRight = if (edge.bottom) radius else square,
                                bottomLeft = if (edge.bottom) radius else square,
                            ),
                        )
                    }
                    drawPath(path, groupFill)
                }
                if (row.showsSeparator && !isDragged) {
                    val y = size.height - bottomPad.toPx() - 0.5f
                    drawLine(
                        color = hairline,
                        start = Offset(innerInset + IconSize.toPx() + IconGap.toPx(), y),
                        end = Offset(size.width - innerEndInset, y),
                        strokeWidth = 1f,
                    )
                }
                when (dropZone) {
                    BookmarkDropZone.INTO -> drawRoundRect(
                        color = accent.copy(alpha = 0.16f),
                        topLeft = Offset(highlightStart.toPx(), 0f),
                        size = Size(
                            size.width - (highlightStart + highlightEnd).toPx(),
                            size.height - bottomPad.toPx(),
                        ),
                        cornerRadius = CornerRadius(RowCorner.toPx()),
                    )
                    BookmarkDropZone.BEFORE, BookmarkDropZone.AFTER -> {
                        val y = if (dropZone == BookmarkDropZone.BEFORE) {
                            1.dp.toPx()
                        } else {
                            size.height - bottomPad.toPx() - 1.dp.toPx()
                        }
                        drawLine(
                            color = accent,
                            start = Offset(innerInset, y),
                            end = Offset(size.width - innerEndInset, y),
                            strokeWidth = 2.5.dp.toPx(),
                        )
                    }
                    null -> Unit
                }
                if (focused) {
                    drawRoundRect(
                        color = accent,
                        topLeft = Offset((highlightStart + 1.dp).toPx(), 1.dp.toPx()),
                        size = Size(
                            size.width - (highlightStart + highlightEnd + 2.dp).toPx(),
                            size.height - bottomPad.toPx() - 2.dp.toPx(),
                        ),
                        cornerRadius = CornerRadius(RowCorner.toPx()),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            }
            .alpha(if (isDragged) 0.35f else 1f)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                // The Menu key and Shift+F10 open the row's menu,
                // the keyboard's long press.
                if ((event.key == Key.Menu || (event.key == Key.F10 && event.isShiftPressed))) {
                    if (currentMenuCount == 0) return@onKeyEvent false
                    menuOpen = true
                    return@onKeyEvent true
                }
                when (event.key) {
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter -> {
                        // A separator has no tap of its own: its
                        // actions are the menu.
                        if (isSeparator && currentMenuCount > 0) {
                            menuOpen = true
                        } else {
                            currentOnTap()
                        }
                        true
                    }
                    else -> false
                }
            }
            .focusable(interactionSource = interaction)
            .pointerInput(row.key) {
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
                if (isSeparator) contentDescription = separatorLabel
                onClick { currentOnTap(); true }
                if (menuCount > 0) onLongClick { menuOpen = true; true }
            },
    ) {
        if (dropZone == BookmarkDropZone.BEFORE) {
            DropGap(row.depth, onGone = { onGapGone(BookmarkDropZone.BEFORE) }) {
                onGapPositioned(BookmarkDropZone.BEFORE, it)
            }
        }
        // The row's own extent, measured outside the gaps: the drop zone is
        // computed from this, so showing a gap never inflates the rect.
        Box(
            Modifier
                .onGloballyPositioned { onPositioned(it.boundsInRoot()) }
                .padding(bottom = bottomPad),
        ) {
            // The press ripple covers only the row itself, on the card it
            // sits on. A folder has none: its card answers the tap.
            if (!isFolder) {
                Box(
                    Modifier
                        .matchParentSize()
                        .padding(start = highlightStart, end = highlightEnd)
                        .clip(rowShape)
                        .indication(interaction, ripple(color = ink)),
                )
            }
            when (row.kind) {
                BookmarkRowKind.SEPARATOR -> SeparatorRow(row.depth)
                else -> BookmarkRowContent(
                    row = row,
                    folderFallback = folderFallback,
                )
            }
        }
        if (dropZone == BookmarkDropZone.AFTER) {
            val depth = row.depth + if (isFolder && row.expanded) 1 else 0
            DropGap(depth, onGone = { onGapGone(BookmarkDropZone.AFTER) }) {
                onGapPositioned(BookmarkDropZone.AFTER, it)
            }
        }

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
                if (canAddSubfolder) {
                    ZenMenuItem(
                        text = { Text(stringResource(R.string.bookmarks_new_folder)) },
                        leadingIcon = { MenuIcon(Icons.Outlined.CreateNewFolder) },
                        onClick = {
                            menuOpen = false
                            onNewSubfolder()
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

/** Where the dragged row would land: a half-transparent card, no outline, no text. */
@Composable
private fun DropGap(depth: Int, onGone: () -> Unit, onBounds: (Rect) -> Unit) {
    // A gap that leaves the list must not leave its last rect behind: the
    // finger would keep a target that is no longer drawn there.
    DisposableEffect(Unit) {
        onDispose { onGone() }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { onBounds(it.boundsInRoot()) }
            .padding(
                start = RowPadding + LevelIndent * depth,
                end = RowPadding + CardTrailingStep * depth,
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

/** A Zen separator: the gap it always was, now with its actions behind a long press. */
@Composable
private fun SeparatorRow(depth: Int) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(12.dp)
            .padding(start = RowPadding + LevelIndent * depth),
    )
}

/** The page's title as one row's icon and name. */
@Composable
private fun BookmarkRowContent(
    row: BookmarkRow,
    folderFallback: String,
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
                end = RowPadding + 4.dp + CardTrailingStep * depth,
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
    }
}

@Composable
private fun BookmarkRowIcon(row: BookmarkRow) {
    if (row.kind == BookmarkRowKind.FOLDER) {
        // The folder of a space, folding open with the row. Its 28dp art is
        // centred in the icon slot, so the title stays where it was.
        Box(Modifier.size(IconSize), contentAlignment = Alignment.Center) {
            ZenFolderSidebarIcon(
                isExpanded = row.expanded,
                modifier = Modifier.wrapContentSize(unbounded = true),
            )
        }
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
        if (row.kind == BookmarkRowKind.SEPARATOR) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(24.dp),
            )
        } else {
            BookmarkRowContent(
                row = row,
                folderFallback = folderFallback,
                depth = 0,
            )
        }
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
