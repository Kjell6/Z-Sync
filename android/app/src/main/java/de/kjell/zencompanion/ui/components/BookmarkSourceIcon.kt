package de.kjell.zencompanion.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.BookmarksSource

/**
 * One bookmark source's mark: the outlined bookmark for the app's own list,
 * a plain ring for Zen (Zen's logo is not ours to use). Both read as outlines,
 * so the two sources tell apart at a glance.
 *
 * iOS: `BookmarkSourceIcon` in `Shared/UI/BookmarkSaveSheet.swift`.
 */
@Composable
internal fun BookmarkSourceIcon(
    source: BookmarksSource,
    size: Dp = 17.dp,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    when (source) {
        BookmarksSource.LOCAL -> Icon(
            imageVector = Icons.Outlined.BookmarkBorder,
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size),
        )
        BookmarksSource.ZEN -> Image(
            painter = painterResource(R.drawable.ic_zen_ring),
            contentDescription = null,
            colorFilter = ColorFilter.tint(tint),
            modifier = modifier.size(size),
        )
    }
}
