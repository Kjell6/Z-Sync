package de.kjell.zencompanion.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.ui.bookmarks.BookmarkDestinationNames
import de.kjell.zencompanion.ui.sheets.SheetContentTopSpacing
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.zenListItemColors

/**
 * What the save sheet starts from: the page's title and address, where it is
 * saved already (null for a new bookmark), and every source with its tree.
 *
 * iOS: `MiniBrowserModel.BookmarkDraft`.
 */
data class BookmarkDraft(
    val title: String,
    val url: String,
    val destination: BookmarkDestination,
    val existing: BookmarkDestination?,
    val sources: List<BookmarksSource>,
    val trees: Map<BookmarksSource, List<BookmarkNode>>,
)
/**
 * Where a bookmark goes, as one small native sheet: a top bar with close and
 * confirm, then grouped list rows for the page's title, the source (a segmented
 * control when both are on) and every place of that source, folders stepped in
 * by depth. No nested menus: each place is one tap. ✓ saves.
 *
 * Styled exactly like the browser's downloads sheet: the app's plain sheet
 * container, its grouped page and its native list rows. Used by the browser's
 * Save tile and by the share screen.
 *
 * iOS: `BookmarkSaveSheet` in `Shared/UI/BookmarkSaveSheet.swift`.
 */
@Composable
internal fun BookmarkSaveSheet(
    draft: BookmarkDraft,
    isSaving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (title: String, destination: BookmarkDestination) -> Unit,
    /** The title edits only for a new bookmark; a saved page only moves. */
    titleEditable: Boolean = draft.existing == null,
) {
    val zen = LocalZenColors.current
    var title by remember(draft) { mutableStateOf(draft.title) }
    var destination by remember(draft) { mutableStateOf(draft.destination) }
    val canSave = !isSaving && title.trim().isNotEmpty()

    // One fill for the whole sheet, handle included: the grouped page the
    // cards sit on, as iOS's inset-grouped list.
    // Sized to its content and opened all the way: a half-open sheet over a
    // full-height list hid the list's bottom spacing under the screen edge,
    // so the last row sat right on the gesture bar.
    ZenSheet(
        onDismiss = onDismiss,
        skipPartiallyExpanded = true,
        containerColor = zen.grouped,
        dismissible = !isSaving,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // The downloads sheet's own top bar: the title between a close on
            // the left and the one confirming action on the right.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, top = SheetContentTopSpacing, bottom = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.bookmark_sheet_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = zen.ink,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 56.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onDismiss,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.common_cancel),
                            tint = zen.ink,
                        )
                    }
                    Box(Modifier.weight(1f))
                    if (isSaving) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(horizontal = 14.dp)
                                .size(20.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        FilledIconButton(
                            onClick = { onSave(title.trim(), destination) },
                            enabled = canSave,
                            shapes = IconButtonDefaults.shapes(),
                            colors = IconButtonDefaults.filledIconButtonColors(
                                containerColor = zen.accent,
                                contentColor = zen.paper,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = stringResource(R.string.bookmark_save_button),
                            )
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item(key = "title") {
                    Column {
                        ZenListGroup {
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = zen.cell),
                                leadingContent = {
                                    Favicon(urlString = draft.url, size = 28.dp)
                                },
                                content = {
                                    Column {
                                        TitleField(
                                            title = title,
                                            onTitleChange = { title = it },
                                            enabled = titleEditable && !isSaving,
                                        )
                                        val link = shownUrl(draft.url)
                                        if (link.isNotEmpty()) {
                                            Text(
                                                text = link,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.MiddleEllipsis,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                        if (error != null) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = zen.ink60,
                                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
                            )
                        }
                    }
                }

                if (draft.sources.size > 1) {
                    item(key = "sources") {
                        SourcePicker(
                            sources = draft.sources,
                            selected = destination.source,
                            enabled = !isSaving,
                            onSelect = { source ->
                                if (source != destination.source) {
                                    destination = BookmarkDestination(source)
                                }
                            },
                        )
                    }
                }

                item(key = "places") {
                    PlacesCard(
                        destination = destination,
                        trees = draft.trees,
                        enabled = !isSaving,
                        onSelect = { destination = it },
                    )
                }
            }
        }
    }
}

/** The page's title, in a plain list row: no box, no second line. */
@Composable
private fun TitleField(
    title: String,
    onTitleChange: (String) -> Unit,
    enabled: Boolean,
) {
    val ink = MaterialTheme.colorScheme.onSurface
    BasicTextField(
        value = title,
        onValueChange = onTitleChange,
        enabled = enabled,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
            if (title.isEmpty()) {
                Text(
                    text = stringResource(R.string.bookmarks_rename_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            inner()
        },
    )
}

/**
 * The page's address without its scheme or a trailing slash, as a browser's
 * bar shows it. Empty when there is nothing to show.
 */
private fun shownUrl(url: String): String {
    var text = url.trim()
    for (prefix in listOf("https://", "http://")) {
        if (text.startsWith(prefix, ignoreCase = true)) {
            text = text.substring(prefix.length)
            break
        }
    }
    return text.removeSuffix("/")
}

/** The source as the Expressive connected button group, when there is a choice. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SourcePicker(
    sources: List<BookmarksSource>,
    selected: BookmarksSource,
    enabled: Boolean,
    onSelect: (BookmarksSource) -> Unit,
) {
    // The app's own neutral lift keeps the control in the sheet's palette;
    // the chosen source goes to ink, the way the browser's toggles do.
    val zen = LocalZenColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        sources.forEachIndexed { index, source ->
            ToggleButton(
                checked = source == selected,
                onCheckedChange = { onSelect(source) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .semantics { role = Role.RadioButton },
                shapes = when {
                    index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    index == sources.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                colors = ToggleButtonDefaults.colors(
                    containerColor = zen.lift,
                    contentColor = zen.ink,
                    disabledContainerColor = zen.lift,
                    disabledContentColor = zen.ink38,
                    checkedContainerColor = zen.ink,
                    checkedContentColor = zen.paper,
                ),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BookmarkSourceIcon(
                        source = source,
                        size = 18.dp,
                        tint = LocalContentColor.current,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(BookmarkDestinationNames.shortTitle(source))
                }
            }
        }
    }
}

/** Every place of the chosen source; the selected one carries a checkmark. */
@Composable
private fun PlacesCard(
    destination: BookmarkDestination,
    trees: Map<BookmarksSource, List<BookmarkNode>>,
    enabled: Boolean,
    onSelect: (BookmarkDestination) -> Unit,
) {
    val source = destination.source
    val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
    val folders = BookmarkDestinationNames.folders(trees[source].orEmpty(), source, folderFallback)
    ZenListGroup {
        PlaceRow(
            title = stringResource(R.string.bookmarks_title),
            depth = 0,
            selected = destination.folderId == null,
            enabled = enabled,
            leading = { BookmarkSourceIcon(source = source, size = 20.dp) },
            onClick = { onSelect(BookmarkDestination(source)) },
        )
        folders.forEach { folder ->
            PlaceRow(
                title = folder.name,
                depth = folder.depth + 1,
                selected = destination.folderId == folder.id,
                enabled = enabled,
                leading = { FolderGlyph() },
                onClick = { onSelect(BookmarkDestination(source, folder.id)) },
            )
        }
    }
}

@Composable
private fun FolderGlyph() {
    Icon(
        painter = androidx.compose.ui.res.painterResource(R.drawable.ic_folder),
        contentDescription = null,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun PlaceRow(
    title: String,
    depth: Int,
    selected: Boolean,
    enabled: Boolean,
    leading: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    ListItem(
        onClick = onClick,
        enabled = enabled,
        // 48dp like the iOS list rows: a one-line ListItem's 56dp reads airy
        // in a half-height sheet.
        modifier = Modifier
            .padding(start = (depth * 18).dp)
            .height(48.dp),
        colors = zenListItemColors(),
        leadingContent = leading,
        trailingContent = if (selected) {
            {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                )
            }
        } else {
            null
        },
        content = {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}
