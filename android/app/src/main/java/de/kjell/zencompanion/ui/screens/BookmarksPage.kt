package de.kjell.zencompanion.ui.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.ui.bookmarks.BookmarkFolderEntry
import de.kjell.zencompanion.ui.bookmarks.BookmarkRow
import de.kjell.zencompanion.ui.bookmarks.BookmarkRowKind
import de.kjell.zencompanion.ui.bookmarks.BookmarksState
import de.kjell.zencompanion.ui.bookmarks.BookmarksUiState
import de.kjell.zencompanion.ui.components.Favicon
import de.kjell.zencompanion.ui.components.ZenFolderSidebarIcon
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.rowPressFeedback
import de.kjell.zencompanion.ui.theme.rowTitleMaxLines
import de.kjell.zencompanion.ui.theme.zenMenuItemColors
import de.kjell.zencompanion.ui.theme.zenSelectedListItemColors

/**
 * The bookmarks list: the app's own bookmarks or the Zen (Firefox Sync) tree,
 * depending on the source setting.
 *
 * A page of the spaces pager (before the first space), and also the same
 * screen whenever bookmarks are opened on their own. Rows follow a space's
 * tab list: a 28dp favicon or folder icon, the title in body type, a vertical
 * 9dp. Long-pressing a row opens its actions; the header walks back out of a
 * folder.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun BookmarksPage(
    /** Opens a bookmark in the mini-browser, exactly like a tab row. */
    onOpenUrl: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    /** Set when the page is opened on its own (a sheet): shows a close button. */
    onClose: (() -> Unit)? = null,
    /** The pager page behind this one handles back itself; a sheet keeps it here. */
    handlesBack: Boolean = true,
    /** The page is the one on screen: only then does it go to the network. */
    isActive: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember(context) { BookmarksState(context, scope) }
    val state by holder.state.collectAsState()
    LaunchedEffect(holder) { holder.start() }

    // The pager composes its neighbours too: read the source at once, but
    // refresh over the network only once this page is the one showing.
    val activeNow by rememberUpdatedState(isActive)
    LaunchedEffect(isActive) {
        // A change notification must not reach the network from a hidden page.
        holder.setActive(isActive)
        if (isActive) holder.refresh()
    }

    // Coming back to the screen re-reads the source, like the spaces refresh:
    // the share sheet may have written a bookmark meanwhile.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && activeNow) holder.refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Back leaves the open folder before it leaves the page.
    BackHandler(enabled = handlesBack && state.folderId != null) {
        holder.closeFolder()
    }

    var showNewFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<BookmarkRow?>(null) }
    var moving by remember { mutableStateOf<BookmarkRow?>(null) }
    var deleting by remember { mutableStateOf<BookmarkRow?>(null) }

    val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
    val topLevelName = stringResource(R.string.bookmarks_title)

    Column(modifier.fillMaxSize()) {
        BookmarksHeader(
            state = state,
            onBack = { holder.closeFolder() },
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

        Box(Modifier.weight(1f).fillMaxWidth()) {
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
                                Box(
                                    Modifier.fillParentMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    BookmarksEmptyState(inFolder = state.folderId != null)
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 10.dp),
                    ) {
                        items(items = state.rows, key = { it.id }) { row ->
                            if (row.kind == BookmarkRowKind.SEPARATOR) {
                                // A kept separator is a record §7.6 allows
                                // deleting; it has no open, rename or move action.
                                BookmarkSeparatorRow(
                                    canDelete = state.canEdit(row),
                                    onDelete = { holder.delete(row.id, row.kind) },
                                )
                            } else {
                                BookmarkListRow(
                                    row = row,
                                    canEdit = state.canEdit(row),
                                    canEditFolders = state.canEditFolders,
                                    folderFallback = folderFallback,
                                    topLevelName = topLevelName,
                                    onOpenFolder = { holder.openFolder(row) },
                                    onOpen = { url, title -> onOpenUrl(url, title) },
                                    onRename = { renaming = row },
                                    onMove = { moving = row },
                                    onDelete = {
                                        if (row.kind == BookmarkRowKind.FOLDER) {
                                            deleting = row
                                        } else {
                                            holder.delete(row.id, row.kind)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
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
                holder.rename(row.id, row.kind, name)
            },
            focusOnOpen = true,
        )
    }

    moving?.let { row ->
        BookmarkMoveDialog(
            destinations = holder.moveDestinations(row.id, topLevelName),
            currentFolderId = state.folderId,
            folderFallback = folderFallback,
            topLevelName = topLevelName,
            onDismiss = { moving = null },
            onConfirm = { folderId ->
                moving = null
                holder.move(row.id, folderId)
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
                        holder.delete(row.id, row.kind)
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
    state: BookmarksUiState,
    onBack: () -> Unit,
    onNewFolder: () -> Unit,
    onClose: (() -> Unit)?,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    val caption = stringResource(
        if (state.source == BookmarksSource.LOCAL) {
            R.string.bookmarks_source_this_app
        } else {
            R.string.bookmarks_source_zen
        },
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 2.dp, bottom = 8.dp),
    ) {
        if (state.folderId != null) {
            IconButton(onClick = onBack, modifier = Modifier.padding(end = 4.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            // Same 28dp slot + 12dp gap as a row's icon, so the title lines up
            // with the list below it, exactly like a space header.
            Box(Modifier.size(28.dp), contentAlignment = Alignment.CenterStart) {
                Icon(
                    imageVector = Icons.Outlined.BookmarkBorder,
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
        }

        Column(Modifier.weight(1f)) {
            Text(
                text = state.folderTitle ?: stringResource(R.string.bookmarks_title),
                style = ZenType.spaceTitle,
                color = ink,
                maxLines = rowTitleMaxLines(),
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = caption,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }

        if (state.canEditFolders) {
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
private fun BookmarksEmptyState(inFolder: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            // The app-wide line is about having no bookmarks at all: it would
            // be wrong in an empty folder that sits inside a list of them.
            text = stringResource(
                if (inFolder) R.string.bookmarks_folder_empty_title else R.string.bookmarks_empty_title,
            ),
            style = ZenType.spaceTitle,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(
                if (inFolder) R.string.bookmarks_folder_empty_detail else R.string.bookmarks_empty_detail,
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkSeparatorRow(
    canDelete: Boolean,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .rowPressFeedback(source)
            .padding(horizontal = 20.dp)
            .padding(vertical = 8.dp)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                onClick = {},
                onLongClick = { if (canDelete) menuOpen = true },
            ),
    ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f))
        ZenMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
        ) {
            ZenMenuGroup(index = 0, count = 1) {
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
                    index = 0,
                    count = 1,
                    colors = zenMenuItemColors(
                        textColor = MaterialTheme.colorScheme.error,
                        iconColor = MaterialTheme.colorScheme.error,
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookmarkListRow(
    row: BookmarkRow,
    canEdit: Boolean,
    canEditFolders: Boolean,
    folderFallback: String,
    topLevelName: String,
    onOpenFolder: () -> Unit,
    onOpen: (String, String?) -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val source = remember { MutableInteractionSource() }
    var menuOpen by remember { mutableStateOf(false) }
    val isFolder = row.kind == BookmarkRowKind.FOLDER
    val isBookmark = row.kind == BookmarkRowKind.BOOKMARK
    val title = row.title.trim().ifEmpty {
        if (isFolder) folderFallback else row.url.orEmpty()
    }
    // Local rows can always be renamed, moved and deleted (folders too, like
    // iOS); Zen rows only offer the actions their kind supports.
    val menuCount = (if (isBookmark) 2 else 0) +
        if (canEdit) 2 + (if (canEditFolders) 1 else 0) else 0

    Surface(
        color = Color.Transparent,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .rowPressFeedback(source)
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                interactionSource = source,
                indication = ripple(color = MaterialTheme.colorScheme.onSurface),
                onClick = {
                    when {
                        isFolder -> onOpenFolder()
                        isBookmark -> onOpen(row.url.orEmpty(), title)
                    }
                },
                onLongClick = { if (menuCount > 0) menuOpen = true },
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 9.dp),
        ) {
            when {
                isFolder -> ZenFolderSidebarIcon(
                    isExpanded = false,
                    modifier = Modifier.size(28.dp),
                )
                else -> Favicon(
                    urlString = row.url.orEmpty(),
                    size = 28.dp,
                    // Most sites do have an icon, but one that cannot be
                    // fetched (example.com, a blocked scrape) keeps the row
                    // readable: the tab rows' own grey square gets a glyph.
                    fallback = {
                        Icon(
                            imageVector = Icons.Outlined.Public,
                            contentDescription = null,
                            tint = LocalZenColors.current.ink.copy(alpha = 0.45f),
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }

            Spacer(Modifier.width(12.dp))

            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = rowTitleMaxLines(),
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            if (isFolder) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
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
                            onOpen(row.url.orEmpty(), title)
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
                if (canEdit) {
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
                    if (canEditFolders) {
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

/** Move a bookmark: the top level first, then every folder it may go into. */
@Composable
private fun BookmarkMoveDialog(
    destinations: List<BookmarkFolderEntry>,
    currentFolderId: String?,
    folderFallback: String,
    topLevelName: String,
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
                    val name = when {
                        destination.id == null -> topLevelName
                        destination.name.trim().isNotEmpty() -> destination.name
                        else -> folderFallback
                    }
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
                enabled = selected != currentFolderId,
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
