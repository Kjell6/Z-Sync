package de.kjell.zencompanion.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.ui.bookmarks.BookmarkDestinationNames
import de.kjell.zencompanion.ui.motion.DampingSharePicker
import de.kjell.zencompanion.ui.motion.StiffnessSharePicker
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuCheck
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuGroupGap
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenSelectableMenuItem
import de.kjell.zencompanion.ui.theme.ZenType
import de.kjell.zencompanion.ui.theme.liftBorder

/** The look of [BookmarkDestinationPicker]: the browser banner's or the share sheet's. */
enum class BookmarkDestinationPickerStyle { BrowserBanner, ShareCapsule }

/** The image a bookmark source carries in menus and pills. */
internal fun bookmarkSourceIcon(source: BookmarksSource): ImageVector = when (source) {
    BookmarksSource.LOCAL -> Icons.Outlined.BookmarkBorder
    BookmarksSource.ZEN -> Icons.Outlined.CollectionsBookmark
}

/**
 * Where a bookmark goes, built like [PinDestinationPicker]: a pill showing
 * the destination; its menu is in two steps. With two sources the first
 * level lists only the sources; each opens its places in the same menu:
 * "Bookmarks" (the source's own top level, like Safari's root row), a
 * divider, then its folders as rows indented only by their nesting depth.
 * With one source its places show right away. A source whose folder holds the
 * destination names that folder as the row's second line.
 * No "Save to Folder…" submenu: the row this menu sits in already says the
 * page is saved, so the menu only answers "where".
 *
 * iOS: `BookmarkDestinationMenus` in `Shared/UI/BookmarkDestinationMenu.swift`.
 */
@Composable
internal fun BookmarkDestinationPicker(
    destination: BookmarkDestination?,
    sources: List<BookmarksSource>,
    trees: Map<BookmarksSource, List<BookmarkNode>>,
    onSelect: (BookmarkDestination) -> Unit,
    modifier: Modifier = Modifier,
    style: BookmarkDestinationPickerStyle = BookmarkDestinationPickerStyle.BrowserBanner,
    compact: Boolean = false,
    enabled: Boolean = true,
    onMenuWillOpen: () -> Unit = {},
    onMenuDidDismiss: () -> Unit = {},
) {
    var mainOpen by remember { mutableStateOf(false) }
    // With two sources the menu opens on the sources; null is that first level.
    var openSource by remember { mutableStateOf<BookmarksSource?>(null) }
    val colors = LocalZenColors.current
    val showsSource = sources.size > 1
    val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
    val topLevel = stringResource(R.string.bookmarks_title)
    val folderGroups = sources.associateWith { source ->
        BookmarkDestinationNames.folders(trees[source].orEmpty(), source, folderFallback)
    }
    val ink = if (style == BookmarkDestinationPickerStyle.ShareCapsule) colors.ink else MaterialTheme.colorScheme.onSurface
    val quietInk = if (style == BookmarkDestinationPickerStyle.ShareCapsule) {
        colors.ink.copy(alpha = 0.6f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val itemStyle: TextStyle = if (style == BookmarkDestinationPickerStyle.ShareCapsule) {
        ZenType.rounded(15, FontWeight.Medium)
    } else {
        MaterialTheme.typography.bodyMedium
    }
    val supportingStyle: TextStyle = if (style == BookmarkDestinationPickerStyle.ShareCapsule) {
        ZenType.rounded(13, FontWeight.Normal)
    } else {
        MaterialTheme.typography.bodySmall
    }

    Box(modifier) {
        val label = destination?.let { BookmarkDestinationNames.title(it, trees, showsSource, compact) }
            ?: stringResource(R.string.bookmarks_title)
        val open = {
            onMenuWillOpen()
            openSource = null
            mainOpen = true
        }
        when (style) {
            BookmarkDestinationPickerStyle.BrowserBanner -> Surface(
                onClick = open,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
                color = Color.Transparent,
                contentColor = ink,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DestinationGlyph(destination, ink, Modifier.size(16.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Outlined.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            BookmarkDestinationPickerStyle.ShareCapsule -> Surface(
                onClick = open,
                enabled = enabled,
                shape = RoundedCornerShape(50),
                color = colors.lift,
                border = liftBorder(),
                modifier = Modifier
                    .padding(top = 28.dp)
                    .alpha(if (enabled) 1f else 0.55f),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                ) {
                    AnimatedContent(
                        targetState = label to destination,
                        transitionSpec = {
                            val spec = androidx.compose.animation.core.spring<Float>(
                                dampingRatio = DampingSharePicker,
                                stiffness = StiffnessSharePicker,
                            )
                            (fadeIn(spec) + scaleIn(initialScale = 0.96f, animationSpec = spec))
                                .togetherWith(fadeOut(spec))
                        },
                        label = "bookmarkPickerContent",
                    ) { (text, target) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            DestinationGlyph(target, colors.ink, Modifier.size(18.dp))
                            Spacer(Modifier.width(9.dp))
                            Text(
                                text = text,
                                style = ZenType.rounded(17, FontWeight.SemiBold),
                                color = colors.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.width(9.dp))
                            Image(
                                painter = painterResource(R.drawable.ic_chevron_up_down),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(colors.ink.copy(alpha = 0.5f)),
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
        }

        ZenMenu(
            expanded = mainOpen,
            onDismissRequest = {
                mainOpen = false
                openSource = null
                onMenuDidDismiss()
            },
        ) {
            val source = openSource ?: sources.singleOrNull()
            if (source == null) {
                // Level 1: only the sources. The one holding the page says where.
                ZenMenuGroup(index = 0, count = 1) {
                    sources.forEachIndexed { index, entrySource ->
                        val current = destination?.takeIf { it.source == entrySource }
                        val place = current?.folderId?.let { folderId ->
                            folderGroups[entrySource].orEmpty()
                                .firstOrNull { folder -> folder.id == folderId }?.name
                                ?: folderFallback
                        }
                        ZenMenuItem(
                            onClick = { openSource = entrySource },
                            text = { Text(BookmarkDestinationNames.sourceTitle(entrySource), style = itemStyle) },
                            index = index,
                            count = sources.size,
                            leadingIcon = {
                                Icon(
                                    bookmarkSourceIcon(entrySource),
                                    contentDescription = null,
                                    tint = ink,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                            supportingText = place?.let {
                                {
                                    Text(
                                        text = it,
                                        style = supportingStyle,
                                        color = quietInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            trailingContent = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = quietInk,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                        )
                    }
                }
            } else {
                // Level 2: the source's places. With two sources a back row
                // returns to the first level, the way a Material sub-menu does.
                if (sources.size > 1) {
                    ZenMenuGroup(index = 0, count = 2) {
                        ZenMenuItem(
                            onClick = { openSource = null },
                            text = { Text(BookmarkDestinationNames.sourceTitle(source), style = itemStyle) },
                            index = 0,
                            count = 1,
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowLeft,
                                    contentDescription = null,
                                    tint = ink,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                        )
                    }
                    ZenMenuGroupGap()
                }
                val entries = folderGroups[source].orEmpty()
                ZenMenuGroup(index = if (sources.size > 1) 1 else 0, count = if (sources.size > 1) 2 else 1) {
                    val atRoot = destination != null && destination.source == source && destination.folderId == null
                    ZenSelectableMenuItem(
                        selected = atRoot,
                        onClick = {
                            mainOpen = false
                            openSource = null
                            onSelect(BookmarkDestination(source))
                            onMenuDidDismiss()
                        },
                        text = { Text(topLevel, style = itemStyle) },
                        index = 0,
                        count = entries.size + 1,
                        leadingIcon = {
                            Icon(
                                bookmarkSourceIcon(source),
                                contentDescription = null,
                                tint = ink,
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        trailingContent = if (atRoot) ({ ZenMenuCheck() }) else null,
                    )
                    if (entries.isNotEmpty()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        )
                        entries.forEachIndexed { index, entry ->
                            // Only nested folders indent, so a long name does not wrap.
                            val indent = "\u2003".repeat(entry.depth)
                            val isSelected = destination != null && destination.source == source && destination.folderId == entry.id
                            ZenSelectableMenuItem(
                                selected = isSelected,
                                onClick = {
                                    mainOpen = false
                                    openSource = null
                                    onSelect(BookmarkDestination(source, entry.id))
                                    onMenuDidDismiss()
                                },
                                text = { Text(indent + entry.name, style = itemStyle) },
                                index = index + 1,
                                count = entries.size + 1,
                                leadingIcon = {
                                    Image(
                                        painter = painterResource(R.drawable.ic_folder),
                                        contentDescription = null,
                                        colorFilter = ColorFilter.tint(ink),
                                        modifier = Modifier.size(20.dp),
                                    )
                                },
                                trailingContent = if (isSelected) ({ ZenMenuCheck() }) else null,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A folder glyph inside a folder, the source's own icon at its root. */
@Composable
private fun DestinationGlyph(destination: BookmarkDestination?, tint: Color, modifier: Modifier) {
    if (destination?.folderId != null) {
        Image(
            painter = painterResource(R.drawable.ic_folder),
            contentDescription = null,
            colorFilter = ColorFilter.tint(tint),
            modifier = modifier,
        )
    } else {
        Icon(
            imageVector = bookmarkSourceIcon(destination?.source ?: BookmarksSource.LOCAL),
            contentDescription = null,
            tint = tint,
            modifier = modifier,
        )
    }
}
