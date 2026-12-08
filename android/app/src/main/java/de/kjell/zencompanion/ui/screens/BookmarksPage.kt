package de.kjell.zencompanion.ui.screens

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.ui.bookmarks.BookmarkDropZone
import de.kjell.zencompanion.ui.bookmarks.BookmarkFolderEntry
import de.kjell.zencompanion.ui.bookmarks.BookmarkRow
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
import de.kjell.zencompanion.ui.bookmarks.BookmarksModel
import de.kjell.zencompanion.ui.bookmarks.BookmarksState
import de.kjell.zencompanion.ui.bookmarks.BookmarksUiState
import de.kjell.zencompanion.ui.bookmarks.bookmarksPageTitle
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.components.bookmarkSourceIcon
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.rowTitleMaxLines
import de.kjell.zencompanion.ui.theme.zenMenuItemColors
import de.kjell.zencompanion.ui.theme.zenSelectedListItemColors

/** The text column's start: the row padding, the 24dp icon and its gap. */
private val TextColumnStart = 20.dp + 24.dp + 14.dp

/** A row's least height, like a plain native list. */
private val RowMinHeight = 48.dp

/** The rounded group under an expanded folder's children: corner, first inset, inset per nesting. */
private val GroupCorner = 12.dp
private val GroupInset = 8.dp
private val GroupNestInset = 6.dp

/** How far a held finger travels before the hold becomes a drag. */
private val DragStartDistance = 10.dp

/**
 * One bookmarks list: the app's own bookmarks ("Custom") or the Zen
 * (Firefox Sync) tree. A page of the spaces pager (before the first space)
 * per effective source, and also the sheet that shows Custom while there is
 * no pager.
 *
 * A plain native list: favicon and title, hairline separators, folders that
 * open in place with their children in a rounded group. Long-press opens a
 * row's actions; long-press and move drags it into a folder or between rows.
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
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 6.dp),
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
                        // A LazyColumn, not a plain Column: Material3's
                        // pull-to-refresh drives itself through nested-scroll
                        // events, so the empty/error state must scroll too.
                        LazyColumn(Modifier.fillMaxSize()) {
                            item {
                                Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                    BookmarksEmptyState()
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp),
                        userScrollEnabled = draggedId == null,
                    ) {
                        items(items = state.rows, key = { it.id }) { row ->
                            val target = dropTarget?.takeIf { it.first == row.id }?.second
                            BookmarkListRow(
                                row = row,
                                state = state,
                                folderFallback = folderFallback,
                                isDragged = row.id == draggedId,
                                dropZone = target,
                                modifier = Modifier.animateItem(
                                    fadeInSpec = tween(180),
                                    placementSpec = spring(stiffness = 600f),
                                    fadeOutSpec = tween(120),
                                ),
                                onPositioned = { rowBounds[row.id] = it },
                                onTap = {
                                    when (row.kind) {
                                        BookmarkRowKind.FOLDER -> holder.toggleExpanded(row.id)
                                        BookmarkRowKind.BOOKMARK -> onOpenUrl(row.url.orEmpty(), row.title.ifBlank { null })
                                        else -> Unit
                                    }
                                },
                                onOpen = { onOpenUrl(row.url.orEmpty(), row.title.ifBlank { null }) },
                                onRename = { renaming = row },
                                onMove = { moving = row },
                                onDelete = {
                                    if (row.kind == BookmarkRowKind.FOLDER) deleting = row else holder.delete(row)
                                },
                                onDragStart = { y ->
                                    draggedId = row.id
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
                                    val targetRow = drop?.let { (id, _) -> holder.state.value.rows.firstOrNull { it.id == id } }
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
                        }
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
                    modifier = Modifier.offset { IntOffset(0, (fingerY - listOriginY - height / 2f).toInt()) },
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = 20.dp, end = 8.dp)
            .padding(top = 2.dp, bottom = 6.dp),
    ) {
        // The same 24dp slot and gap as a row's icon, so the title lines up
        // with the list below it.
        Icon(
            imageVector = bookmarkSourceIcon(source),
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            style = ZenType.spaceTitle,
            color = ink,
            maxLines = rowTitleMaxLines(),
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (canAddFolders) {
            IconButton(onClick = onNewFolder) {
                Icon(
                    imageVector = Icons.Outlined.CreateNewFolder,
                    contentDescription = stringResource(R.string.bookmarks_new_folder),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onClose != null) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.common_done),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BookmarksEmptyState() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.bookmarks_empty_title),
            style = ZenType.spaceTitle,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.bookmarks_empty_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/**
 * One row: icon, title, and for a folder the chevron that turns as it opens.
 * The rounded groups of the folders it sits in, its hairline and the drop
 * marks are drawn behind it, so rows never indent.
 */
@Composable
private fun BookmarkListRow(
    row: BookmarkRow,
    state: BookmarksUiState,
    folderFallback: String,
    isDragged: Boolean,
    dropZone: BookmarkDropZone?,
    modifier: Modifier,
    onPositioned: (Rect) -> Unit,
    onTap: () -> Unit,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val zen = LocalZenColors.current
    val interaction = remember { MutableInteractionSource() }
    var menuOpen by remember { mutableStateOf(false) }
    val coordinates = remember { arrayOfNulls<LayoutCoordinates>(1) }

    val isBookmark = row.kind == BookmarkRowKind.BOOKMARK
    val canRename = state.canRename(row)
    val canMove = state.canMove(row)
    val canDelete = state.canDelete(row)
    val menuCount = (if (isBookmark) 2 else 0) +
        (if (canRename) 1 else 0) + (if (canMove) 1 else 0) + (if (canDelete) 1 else 0)
    val gesturesOn = row.kind != BookmarkRowKind.EMPTY

    val currentOnTap by rememberUpdatedState(onTap)
    val currentMenuCount by rememberUpdatedState(menuCount)
    val currentCanMove by rememberUpdatedState(canMove)
    val currentOnDragStart by rememberUpdatedState(onDragStart)
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)

    val groupFill = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
    val hairline = zen.separator
    val accent = MaterialTheme.colorScheme.primary
    val chevronTurn by animateFloatAsState(if (row.expanded) 90f else 0f, label = "folderChevron")
    val topPad = if (row.groups.any { it.top }) 4.dp else 0.dp
    val bottomPad = if (row.groups.any { it.bottom }) 4.dp else 0.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned {
                coordinates[0] = it
                onPositioned(it.boundsInRoot())
            }
            .drawBehind {
                // The groups of the open folders around this row, outermost first.
                row.groups.forEachIndexed { level, edge ->
                    val inset = (GroupInset + GroupNestInset * level).toPx()
                    val corner = CornerRadius(GroupCorner.toPx())
                    val path = Path().apply {
                        addRoundRect(
                            RoundRect(
                                rect = Rect(inset, 0f, size.width - inset, size.height),
                                topLeft = if (edge.top) corner else CornerRadius.Zero,
                                topRight = if (edge.top) corner else CornerRadius.Zero,
                                bottomLeft = if (edge.bottom) corner else CornerRadius.Zero,
                                bottomRight = if (edge.bottom) corner else CornerRadius.Zero,
                            ),
                        )
                    }
                    drawPath(path, groupFill)
                }
                val innerInset = if (row.groups.isEmpty()) 0f else (GroupInset + GroupNestInset * (row.groups.size - 1)).toPx()
                if (row.showsSeparator && !isDragged) {
                    val y = size.height - bottomPad.toPx() - 0.5f
                    drawLine(
                        color = hairline,
                        start = Offset(TextColumnStart.toPx(), y),
                        end = Offset(size.width - innerInset, y),
                        strokeWidth = 1f,
                    )
                }
                when (dropZone) {
                    BookmarkDropZone.INTO -> drawRoundRect(
                        color = accent.copy(alpha = 0.16f),
                        topLeft = Offset(innerInset + 4.dp.toPx(), topPad.toPx()),
                        size = Size(size.width - 2 * (innerInset + 4.dp.toPx()), size.height - topPad.toPx() - bottomPad.toPx()),
                        cornerRadius = CornerRadius(10.dp.toPx()),
                    )
                    BookmarkDropZone.BEFORE, BookmarkDropZone.AFTER -> {
                        val y = if (dropZone == BookmarkDropZone.BEFORE) topPad.toPx() else size.height - bottomPad.toPx()
                        drawLine(
                            color = accent,
                            start = Offset(TextColumnStart.toPx() - 6.dp.toPx(), y),
                            end = Offset(size.width - innerInset - 8.dp.toPx(), y),
                            strokeWidth = 2.5.dp.toPx(),
                        )
                        drawCircle(accent, radius = 4.dp.toPx(), center = Offset(TextColumnStart.toPx() - 6.dp.toPx(), y))
                    }
                    null -> Unit
                }
            }
            .padding(top = topPad, bottom = bottomPad)
            .alpha(if (isDragged) 0.35f else 1f)
            .then(
                if (!gesturesOn) {
                    Modifier
                } else {
                    Modifier
                        .indication(interaction, ripple(color = MaterialTheme.colorScheme.onSurface))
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
                                        currentOnTap()
                                    }
                                    return@awaitEachGesture
                                }
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                var travelled = Offset.Zero
                                var dragging = false
                                val finished = drag(held.id) { change ->
                                    travelled += change.positionChange()
                                    val rootY = coordinates[0]?.localToRoot(change.position)?.y
                                    if (!dragging && currentCanMove && travelled.getDistance() > dragStart && rootY != null) {
                                        dragging = true
                                        interaction.tryEmit(PressInteraction.Cancel(press))
                                        currentOnDragStart(rootY)
                                    } else if (dragging && rootY != null) {
                                        currentOnDrag(rootY)
                                    }
                                    change.consume()
                                }
                                if (dragging) {
                                    if (finished) currentOnDragEnd() else currentOnDragCancel()
                                } else {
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
                        }
                },
            ),
    ) {
        when (row.kind) {
            BookmarkRowKind.SEPARATOR -> Box(
                Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .padding(start = TextColumnStart, end = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.fillMaxWidth().height(1.dp).drawBehind { drawRect(hairline) })
            }
            BookmarkRowKind.EMPTY -> Text(
                text = stringResource(R.string.bookmarks_folder_empty_title),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(start = TextColumnStart, end = 20.dp, top = 12.dp, bottom = 12.dp),
            )
            else -> BookmarkRowContent(
                row = row,
                folderFallback = folderFallback,
                chevronTurn = chevronTurn,
            )
        }

        ZenMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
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
) {
    val isFolder = row.kind == BookmarkRowKind.FOLDER
    val title = row.title.trim().ifEmpty { if (isFolder) folderFallback else row.url.orEmpty() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RowMinHeight)
            .padding(start = 20.dp, end = 16.dp),
    ) {
        BookmarkRowIcon(row)
        Spacer(Modifier.width(14.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp),
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isFolder) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(22.dp)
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
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.primary),
            modifier = Modifier.size(24.dp).padding(2.dp),
        )
    } else {
        Favicon(
            urlString = row.url.orEmpty(),
            size = 24.dp,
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
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 10.dp,
        tonalElevation = 4.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
    ) {
        if (row.kind == BookmarkRowKind.SEPARATOR) {
            Box(Modifier.fillMaxWidth().height(24.dp))
        } else {
            BookmarkRowContent(row = row, folderFallback = folderFallback, chevronTurn = 0f)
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
