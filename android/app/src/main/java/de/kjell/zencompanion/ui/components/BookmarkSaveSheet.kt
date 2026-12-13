package de.kjell.zencompanion.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.ui.sheets.SheetContentTopSpacing
import de.kjell.zencompanion.ui.sheets.ZenSheet
import de.kjell.zencompanion.ui.theme.LocalZenColors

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
 * Where a bookmark goes: the app's sheet with its own top bar (close, title,
 * confirm), then the page as a card, the sources as [BookmarkSourceSwitcher]
 * and the source's folders as [BookmarkFolderPicker], drawn like the drawer's
 * bookmarks page. ✓ saves. Used by the browser's Save tile; the share screen
 * shows the same switcher and picker under its own page header.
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
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 32.dp),
            ) {
                item(key = "title") {
                    Column {
                        // The page as a card in the folders' own fill.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(BookmarkCardCorner))
                                .background(bookmarkCardFill())
                                .padding(horizontal = 14.dp, vertical = 14.dp),
                        ) {
                            Favicon(urlString = draft.url, size = 30.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                TitleField(
                                    title = title,
                                    onTitleChange = { title = it },
                                    enabled = titleEditable && !isSaving,
                                )
                                val link = shownUrl(draft.url)
                                if (link.isNotEmpty()) {
                                    Text(
                                        text = link,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = zen.ink.copy(alpha = 0.5f),
                                        maxLines = 1,
                                        overflow = TextOverflow.MiddleEllipsis,
                                    )
                                }
                            }
                        }
                        if (error != null) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(start = 14.dp, top = 10.dp),
                            )
                        }
                    }
                }

                if (draft.sources.size > 1) {
                    item(key = "sources") {
                        BookmarkSourceSwitcher(
                            sources = draft.sources,
                            selected = destination.source,
                            enabled = !isSaving,
                            onSelect = { destination = BookmarkDestination(it) },
                            modifier = Modifier.padding(top = 22.dp),
                        )
                    }
                }

                item(key = "places") {
                    BookmarkFolderPicker(
                        destination = destination,
                        trees = draft.trees,
                        enabled = !isSaving,
                        onSelect = { destination = it },
                        modifier = Modifier.padding(top = if (draft.sources.size > 1) 14.dp else 22.dp),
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
    val ink = LocalZenColors.current.ink
    BasicTextField(
        value = title,
        onValueChange = onTitleChange,
        enabled = enabled,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink, fontWeight = FontWeight.SemiBold),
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
