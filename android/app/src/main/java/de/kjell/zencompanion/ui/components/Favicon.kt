package de.kjell.zencompanion.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.favicon.FaviconResolver
import de.kjell.zencompanion.ui.theme.FaviconPlaceholder
import de.kjell.zencompanion.ui.theme.FaviconPlaceholderDark
import de.kjell.zencompanion.ui.theme.LocalZenColors

/**
 * Port of `Favicon` (Shared/ZenTheme.swift): bare favicon with continuous
 * rounded corners (`size * 0.22`), plain gray rounded square when no icon is
 * available. No background box; a caller may pass a glyph for the empty square.
 */
@Composable
fun Favicon(
    urlString: String,
    modifier: Modifier = Modifier,
    directURL: String? = null,
    dataURL: String? = null,
    size: Dp,
    /**
     * Drawn centred in the placeholder square while no image is available, so
     * a row with no fetchable icon still says what it is (a bookmark's globe)
     * instead of showing a blank grey block.
     */
    fallback: (@Composable BoxScope.() -> Unit)? = null,
) {
    val cacheKey = FaviconResolver.cacheKey(pageURL = urlString, directURL = directURL, dataURL = dataURL)
    val colors = LocalZenColors.current

    var image by remember(cacheKey) { mutableStateOf(cacheKey?.let { FaviconLoader.cached(it) }) }
    LaunchedEffect(cacheKey) {
        if (cacheKey == null) {
            image = null
            return@LaunchedEffect
        }
        // Cached icons are applied synchronously: no loader hop, no
        // placeholder flash when a pager page is rebuilt on a space switch.
        image = FaviconLoader.cached(cacheKey) ?: FaviconLoader.image(urlString, directURL, dataURL)
    }

    val shape = RoundedCornerShape(size * 0.22f)
    // iOS parity: the loaded image is rendered bare (transparent), so round
    // favicons keep their transparent corners. The gray placeholder square
    // only backs the icon while/when no image is available.
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .then(
                if (image == null) {
                    Modifier.background(if (colors.isDark) FaviconPlaceholderDark else FaviconPlaceholder)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        image?.let { bmp ->
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(size),
            )
        }
        if (image == null && fallback != null) fallback()
    }
}
