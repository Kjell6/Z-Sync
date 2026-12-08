package de.kjell.zencompanion.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.ui.bookmarks.bookmarksPageTitle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.components.BookmarkSourceIcon
import de.kjell.zencompanion.ui.components.ZenIconView
import de.kjell.zencompanion.ui.motion.DampingSwitcherExtra
import de.kjell.zencompanion.ui.motion.StiffnessSwitcherExtra

/**
 * Native Material 3 Space Switcher indicator dots / icons.
 *
 * Layout contract: never grows wider than the screen. Items shrink slightly
 * with many spaces, and the row scrolls horizontally (centered while it fits).
 */
@Composable
fun SpaceSwitcher(
    spaces: List<ZenSpaces.ZenSpace>,
    selectedIndex: Int,
    /** One leading glyph per bookmarks page, before the spaces (Custom, then Zen). */
    bookmarkSources: List<BookmarksSource> = emptyList(),
    /** The bookmarks page showing (its index), or null while a space shows. */
    bookmarksPage: Int? = null,
    onSelect: (Int) -> Unit,
    onShowBookmarks: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val fallbackName = stringResource(R.string.share_workspace)
    val bookmarkPageCount = bookmarkSources.size
    val showingBookmarks = bookmarksPage != null && bookmarkPageCount > 0
    // A thin rule sits between the bookmark pages and the spaces, and counts
    // as one more item in the row.
    val hasDivider = bookmarkPageCount > 0 && spaces.isNotEmpty()

    // Shrink touch targets slightly as the count grows so more spaces fit
    // without scrolling; beyond that the LazyRow scrolls. The row holds the
    // bookmarks item in front of the spaces (iOS: `spaces.count + 1`), so the
    // thresholds count that leading item too.
    val itemCount = spaces.size + bookmarkPageCount + if (hasDivider) 1 else 0
    val itemWidth: Dp = when {
        itemCount <= 5 -> 36.dp
        itemCount <= 8 -> 32.dp
        else -> 30.dp
    }
    val spacing: Dp = when {
        itemCount <= 5 -> 16.dp
        itemCount <= 8 -> 10.dp
        else -> 8.dp
    }
    val iconSize: Dp = when {
        itemCount <= 5 -> 22.dp
        itemCount <= 8 -> 20.dp
        else -> 18.dp
    }

    val listState = rememberLazyListState()
    // Row height. The icons here are smaller than iOS's (22dp vs 26pt), so a
    // 6dp gap read tighter than the same 6pt there. 38dp leaves 8dp of air,
    // which matches the gap the iOS switcher shows next to the action bar.
    val itemHeight = 38.dp

    // Keep a restored selection (e.g. index 7 of 8) visible on first
    // composition and follow taps and swipes: the bookmarks page is item 0,
    // space `n` comes after the bookmark glyphs and their divider.
    LaunchedEffect(spaces.size, selectedIndex, bookmarksPage, bookmarkPageCount) {
        val item = pagerPageFor(selectedIndex, bookmarksPage, bookmarkPageCount)
        if (item < spaces.size + bookmarkPageCount) {
            // The divider is one more item before every space.
            val listIndex = if (item < bookmarkPageCount) item else item + if (hasDivider) 1 else 0
            listState.animateScrollToItem(listIndex.coerceAtLeast(0))
        }
    }

    LazyRow(
        state = listState,
        verticalAlignment = Alignment.CenterVertically,
        // Centered while the content fits, scrollable once it overflows.
        // fillMaxWidth constrains the row to the screen: it can never push
        // the parent Column wider, unlike a plain Row with many items.
        horizontalArrangement = Arrangement.spacedBy(spacing, Alignment.CenterHorizontally),
        contentPadding = PaddingValues(horizontal = 20.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        // The bookmarks page comes before the first space in the pager, so its
        // glyph does too. It is the one item that is not a space.
        items(
            count = bookmarkPageCount,
            key = { index -> "bookmarks-${bookmarkSources[index].storageValue}" },
        ) { index ->
            val source = bookmarkSources[index]
            SwitcherGlyphItem(
                isSelected = showingBookmarks && bookmarksPage == index,
                label = bookmarksPageTitle(source, showsSource = bookmarkPageCount > 1),
                itemWidth = itemWidth,
                itemHeight = itemHeight,
                iconSize = iconSize,
                onClick = { onShowBookmarks(index) },
            ) {
                BookmarkSourceIcon(
                    source = source,
                    size = iconSize,
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        // A thin rule between the bookmark pages and the spaces, so the two
        // kinds of item do not read as one run.
        if (hasDivider) {
            item(key = "bookmark-space-divider") {
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .height(iconSize * 0.9f)
                        .background(
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f),
                            shape = CircleShape,
                        ),
                )
            }
        }
        items(
            count = spaces.size,
            key = { index -> spaces[index].id },
        ) { index ->
            val space = spaces[index]
            SwitcherItem(
                space = space,
                isSelected = !showingBookmarks && index == selectedIndex,
                label = space.name.ifEmpty { fallbackName },
                itemWidth = itemWidth,
                itemHeight = itemHeight,
                iconSize = iconSize,
                onClick = { onSelect(index) },
            )
        }
    }
}

/** One switcher item that is not a space (today: the bookmarks page). */
@Composable
private fun SwitcherGlyphItem(
    isSelected: Boolean,
    label: String,
    itemWidth: Dp,
    itemHeight: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val opacity by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0.35f,
        animationSpec = spring(
            dampingRatio = DampingSwitcherExtra,
            stiffness = StiffnessSwitcherExtra,
        ),
        label = "switchOpacity",
    )
    Box(
        Modifier
            .size(width = itemWidth, height = itemHeight)
            .alpha(opacity)
            .clickable(
                onClick = onClick,
                interactionSource = null,
                indication = androidx.compose.material3.ripple(bounded = false, radius = 20.dp),
            )
            .semantics {
                this.selected = isSelected
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun SwitcherItem(
    space: ZenSpaces.ZenSpace,
    isSelected: Boolean,
    label: String,
    itemWidth: Dp,
    itemHeight: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val opacity by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0.35f,
        animationSpec = spring(
            dampingRatio = DampingSwitcherExtra,
            stiffness = StiffnessSwitcherExtra,
        ),
        label = "switchOpacity",
    )
    Box(
        Modifier
            .size(width = itemWidth, height = itemHeight)
            .alpha(opacity)
            .clickable(
                onClick = onClick,
                interactionSource = null,
                indication = androidx.compose.material3.ripple(bounded = false, radius = 20.dp),
            )
            .semantics {
                this.selected = isSelected
                contentDescription = label
            },
        contentAlignment = Alignment.Center,
    ) {
        if (!space.icon.isNullOrEmpty()) {
            ZenIconView(icon = space.icon, size = iconSize, foreground = onSurface)
        } else {
            Box(
                Modifier
                    .size(8.dp)
                    .background(onSurface, CircleShape),
            )
        }
    }
}
