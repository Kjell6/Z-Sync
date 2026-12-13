package de.kjell.zencompanion.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarkDestination
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.ui.bookmarks.BookmarkDestinationNames
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.util.Haptics

/**
 * A folder of a bookmark source with its subfolders. Mirrors
 * [BookmarkDestinationNames.folders]: Zen's Mobile Bookmarks is the root, the
 * synthetic `unfiled` is skipped but its children are walked.
 *
 * iOS: `FolderTreeNode` in `Shared/UI/BookmarkSaveSheet.swift`.
 */
internal data class FolderTreeNode(
    val id: String,
    val name: String,
    val children: List<FolderTreeNode>,
) {
    companion object {
        private const val ZEN_MOBILE = "mobile"

        fun tree(tree: List<BookmarkNode>, source: BookmarksSource, folderFallback: String): List<FolderTreeNode> {
            val visited = mutableSetOf<String>()
            fun build(nodes: List<BookmarkNode>): List<FolderTreeNode> {
                val out = mutableListOf<FolderTreeNode>()
                for (node in nodes) {
                    if (node.kind != BookmarkNodeKind.FOLDER || !visited.add(node.id)) continue
                    if (node.isSynthetic) {
                        out += build(node.children)
                        continue
                    }
                    out += FolderTreeNode(
                        id = node.id,
                        name = node.title.trim().ifEmpty { folderFallback },
                        children = build(node.children),
                    )
                }
                return out
            }
            return when (source) {
                BookmarksSource.LOCAL -> build(tree)
                BookmarksSource.ZEN -> {
                    val mobile = tree.firstOrNull { it.id == ZEN_MOBILE }?.let { build(it.children) }.orEmpty()
                    mobile + build(tree.filter { it.id != ZEN_MOBILE })
                }
            }
        }

        /** The folders from the outermost one down to [id], or null. */
        fun path(id: String, nodes: List<FolderTreeNode>): List<FolderTreeNode>? {
            for (node in nodes) {
                if (node.id == id) return listOf(node)
                path(id, node.children)?.let { return listOf(node) + it }
            }
            return null
        }
    }
}

/**
 * The bookmark sources as round buttons: the chosen one grows sideways into a
 * capsule that also names its source, filled with the accent. Leading in the
 * browser's sheet, centred on the share screen.
 *
 * iOS: `BookmarkSourceSwitcher` (Liquid Glass there).
 */
@Composable
internal fun BookmarkSourceSwitcher(
    sources: List<BookmarksSource>,
    selected: BookmarksSource,
    enabled: Boolean,
    onSelect: (BookmarksSource) -> Unit,
    modifier: Modifier = Modifier,
    centered: Boolean = false,
) {
    val zen = LocalZenColors.current
    val context = LocalContext.current
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(
            10.dp,
            if (centered) Alignment.CenterHorizontally else Alignment.Start,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sources.forEach { source ->
            val on = source == selected
            val label = BookmarkDestinationNames.sourceTitle(source)
            Surface(
                onClick = {
                    if (!on) {
                        Haptics.perform(context, Haptics.Kind.SELECTION)
                        onSelect(source)
                    }
                },
                enabled = enabled,
                shape = RoundedCornerShape(percent = 50),
                color = if (on) zen.accent else zen.lift,
                contentColor = if (on) zen.paper else zen.ink,
                modifier = Modifier.semantics {
                    this.selected = on
                    contentDescription = label
                },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .animateContentSize(spring(dampingRatio = 0.72f, stiffness = 500f))
                        .heightIn(min = 48.dp)
                        .widthIn(min = 48.dp)
                        .padding(horizontal = if (on) 18.dp else 0.dp),
                ) {
                    BookmarkSourceIcon(source = source, size = 20.dp, tint = if (on) zen.paper else zen.ink)
                    AnimatedVisibility(
                        visible = on,
                        enter = fadeIn() + expandHorizontally(expandFrom = Alignment.Start),
                        exit = fadeOut() + shrinkHorizontally(shrinkTowards = Alignment.Start),
                    ) {
                        Text(
                            text = BookmarkDestinationNames.shortTitle(source),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = zen.paper,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

private val RowHeight = 50.dp
private val RowPadding = 14.dp
private val LevelIndent = 14.dp
private val CardBottom = 6.dp
private val CardTrailingStep = 8.dp
private val IconSize = 24.dp
private val IconGap = 14.dp
private const val ROOT_ID = "\u0000root"

/** The card's corner and fill, shared with the sheet's page card. */
internal val BookmarkCardCorner = 20.dp

@Composable
internal fun bookmarkCardFill(): Color {
    val zen = LocalZenColors.current
    return zen.ink.copy(alpha = if (zen.isDark) 0.07f else 0.05f)
}

/**
 * A source's folders as the drawer's bookmarks page draws them: one card whose
 * first row is the source's top level, open folders as nested cards inside it.
 *
 * Opening and choosing are separate: a tap on a folder opens or closes it, the
 * round mark on the right chooses it. The folders above the chosen one start
 * open; a closed one that holds the choice tints its icon.
 *
 * iOS: `BookmarkFolderPicker` in `Shared/UI/BookmarkSaveSheet.swift`.
 */
@Composable
internal fun BookmarkFolderPicker(
    destination: BookmarkDestination,
    trees: Map<BookmarksSource, List<BookmarkNode>>,
    enabled: Boolean,
    onSelect: (BookmarkDestination) -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = destination.source
    val folderFallback = stringResource(R.string.bookmarks_folder_fallback)
    val folders = remember(trees, source, folderFallback) {
        FolderTreeNode.tree(trees[source].orEmpty(), source, folderFallback)
    }
    val ancestors = remember(folders, destination.folderId) {
        destination.folderId
            ?.let { FolderTreeNode.path(it, folders) }
            ?.dropLast(1)
            ?.map { it.id }
            ?.toSet()
            .orEmpty()
    }
    var expanded by remember(source) { mutableStateOf(ancestors) }
    // The share screen's trees, and its remembered folder, arrive after it
    // appears: open the way to the chosen folder whenever either changes.
    // Folders opened or closed by hand stay as they are.
    LaunchedEffect(folders, ancestors) { expanded = expanded + ancestors }

    val context = LocalContext.current
    val state = PickerState(
        destination = destination,
        ancestors = ancestors,
        expanded = expanded,
        enabled = enabled,
        toggle = { id -> expanded = if (id in expanded) expanded - id else expanded + id },
        choose = { next ->
            if (next != destination) {
                Haptics.perform(context, Haptics.Kind.SELECTION)
                onSelect(next)
            }
        },
    )
    Box(modifier.fillMaxWidth()) {
        FolderCard(
            node = FolderTreeNode(ROOT_ID, BookmarkDestinationNames.sourceTitle(source), folders),
            level = 0,
            state = state,
        )
    }
}

private class PickerState(
    val destination: BookmarkDestination,
    val ancestors: Set<String>,
    val expanded: Set<String>,
    val enabled: Boolean,
    val toggle: (String) -> Unit,
    val choose: (BookmarkDestination) -> Unit,
)

private fun cardInsets(level: Int): Pair<Dp, Dp> =
    if (level == 0) 0.dp to 0.dp
    else (8.dp + LevelIndent * (level - 1)) to (8.dp + CardTrailingStep * (level - 1))

@Composable
private fun FolderCard(node: FolderTreeNode, level: Int, state: PickerState) {
    val isRoot = node.id == ROOT_ID
    val isOpen = isRoot || (node.id in state.expanded && node.children.isNotEmpty())
    val (start, end) = cardInsets(level)
    val corner = if (isRoot) BookmarkCardCorner else BookmarkCardCorner - 4.dp - (minOf(level, 3) * 1).dp
    val fill = bookmarkCardFill()
    val cardAlpha by animateFloatAsState(if (isOpen) 1f else 0f, label = "folderCard")
    Box(Modifier.fillMaxWidth()) {
        // The card behind the row and its children; the row itself never moves.
        Box(
            Modifier
                .matchParentSize()
                .padding(start = start, end = end, top = if (isRoot) 0.dp else 2.dp)
                .clip(RoundedCornerShape(corner))
                .background(fill.copy(alpha = fill.alpha * cardAlpha)),
        )
        Column(Modifier.fillMaxWidth()) {
            FolderRow(node, level, isOpen, isRoot, state)
            AnimatedVisibility(
                visible = isOpen,
                enter = fadeIn() + expandVertically(expandFrom = Alignment.Top),
                exit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top),
            ) {
                Column(Modifier.fillMaxWidth().padding(bottom = CardBottom)) {
                    node.children.forEach { child -> FolderCard(child, level + 1, state) }
                }
            }
        }
    }
}

@Composable
private fun FolderRow(node: FolderTreeNode, level: Int, isOpen: Boolean, isRoot: Boolean, state: PickerState) {
    val zen = LocalZenColors.current
    val destination = state.destination
    val chosen = if (isRoot) destination.folderId == null else destination.folderId == node.id
    val holdsChoice = !isOpen && node.id in state.ancestors
    val canOpen = !isRoot && node.children.isNotEmpty()
    val next = BookmarkDestination(destination.source, if (isRoot) null else node.id)
    val chevronTurn by animateFloatAsState(if (isOpen) 90f else 0f, label = "folderChevron")
    val iconTint = if (holdsChoice) zen.accent else zen.ink.copy(alpha = 0.7f)
    val (_, trailingInset) = cardInsets(level)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(RowHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .height(RowHeight)
                .clickable(enabled = state.enabled, role = Role.Button) {
                    if (canOpen) state.toggle(node.id) else state.choose(next)
                }
                .padding(start = RowPadding + LevelIndent * level),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isRoot) {
                BookmarkSourceIcon(source = destination.source, size = 22.dp, tint = iconTint)
            } else {
                Image(
                    painter = painterResource(R.drawable.ic_folder),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(iconTint),
                    modifier = Modifier.size(IconSize),
                )
            }
            Spacer(Modifier.width(IconGap))
            Text(
                text = node.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = zen.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (canOpen) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = zen.ink.copy(alpha = 0.35f),
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .size(18.dp)
                        .rotate(chevronTurn),
                )
            }
            Spacer(Modifier.width(8.dp))
        }
        // The choice: its own target, so opening a folder never picks it.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .padding(end = 2.dp + trailingInset)
                .size(width = 52.dp, height = RowHeight)
                .selectable(
                    selected = chosen,
                    enabled = state.enabled,
                    role = Role.RadioButton,
                    onClick = { state.choose(next) },
                )
                .semantics { contentDescription = "Save in ${node.name}" },
        ) {
            Icon(
                imageVector = if (chosen) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                contentDescription = null,
                tint = if (chosen) zen.accent else zen.ink.copy(alpha = 0.28f),
                modifier = Modifier.size(24.dp),
            )
        }
    }
}
