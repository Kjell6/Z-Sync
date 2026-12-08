package de.kjell.zencompanion.ui.theme

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Outer corner of a segmented list group (Material 3 Expressive "large
 * increased"), shared by settings, history and downloads.
 */
internal val ZenListCardCorner: Dp = 20.dp

/** Corner where two segments of one group meet. */
internal val ZenListSegmentCorner: Dp = 4.dp

/** Gap between two segments of one group. */
internal val ZenListSegmentGap: Dp = 2.dp

/** [ZenListCardCorner] as a shape, for surfaces built by hand. */
internal val ZenListCardShape: Shape = RoundedCornerShape(ZenListCardCorner)

/** The segment fill: Material's bright surface on the container-tone page. */
@Composable
internal fun zenListSegmentColor(): Color = MaterialTheme.colorScheme.surfaceBright

/** Where each segment was placed, read back when the group draws. */
private class SegmentBounds {
    val tops = ArrayList<Int>()
    val heights = ArrayList<Int>()
    var width = 0
}

/**
 * A Material 3 Expressive segmented list: every child of the group is its own
 * segment, separated by a small gap, with the large corner at the group's two
 * ends and the small corner where segments meet. Children paint no background
 * of their own; the group draws the segments and clips their content (and its
 * ripple) to them.
 */
@Composable
internal fun ZenListGroup(
    modifier: Modifier = Modifier,
    @Suppress("UNUSED_PARAMETER") shape: Shape = ZenListCardShape,
    content: @Composable () -> Unit,
) {
    val fill = zenListSegmentColor()
    val bounds = remember { SegmentBounds() }
    Layout(
        content = content,
        modifier = modifier
            .fillMaxWidth()
            .drawWithContent {
                val outer = ZenListCardCorner.toPx()
                val inner = ZenListSegmentCorner.toPx()
                val path = Path()
                val count = bounds.tops.size
                for (i in 0 until count) {
                    val top = if (i == 0) outer else inner
                    val bottom = if (i == count - 1) outer else inner
                    path.addRoundRect(
                        RoundRect(
                            left = 0f,
                            top = bounds.tops[i].toFloat(),
                            right = bounds.width.toFloat(),
                            bottom = (bounds.tops[i] + bounds.heights[i]).toFloat(),
                            topLeftCornerRadius = CornerRadius(top),
                            topRightCornerRadius = CornerRadius(top),
                            bottomRightCornerRadius = CornerRadius(bottom),
                            bottomLeftCornerRadius = CornerRadius(bottom),
                        ),
                    )
                }
                drawPath(path, fill)
                clipPath(path) { this@drawWithContent.drawContent() }
            },
    ) { measurables, constraints ->
        val gap = ZenListSegmentGap.roundToPx()
        val width = constraints.maxWidth
        val placeables = measurables.map {
            it.measure(constraints.copy(minWidth = width, minHeight = 0))
        }
        val visible = placeables.filter { it.height > 0 }
        val height = visible.sumOf { it.height } + gap * (visible.size - 1).coerceAtLeast(0)
        layout(width, height) {
            bounds.tops.clear()
            bounds.heights.clear()
            bounds.width = width
            var y = 0
            placeables.forEach { placeable ->
                placeable.place(0, y)
                if (placeable.height > 0) {
                    bounds.tops += y
                    bounds.heights += placeable.height
                    y += placeable.height + gap
                }
            }
        }
    }
}

/**
 * Transparent list item colors so a row sits on its segment instead of
 * painting a second surface over it.
 */
@Composable
internal fun zenListItemColors(
    containerColor: Color = Color.Transparent,
    headlineColor: Color = MaterialTheme.colorScheme.onSurface,
): ListItemColors =
    ListItemDefaults.colors(
        containerColor = containerColor,
        headlineColor = headlineColor,
        leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
        supportingColor = MaterialTheme.colorScheme.onSurfaceVariant,
        trailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    )

/**
 * [zenListItemColors] for a single-choice list (a Move to Folder picker): the
 * selected row takes the app's primary tint. The library default is
 * `secondaryContainer`, which the app's color scheme never sets, so it would
 * land on the baseline Material purple.
 */
@Composable
internal fun zenSelectedListItemColors(): ListItemColors =
    ListItemDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
        leadingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        trailingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
        selectedContentColor = MaterialTheme.colorScheme.primary,
        selectedLeadingContentColor = MaterialTheme.colorScheme.primary,
        selectedSupportingContentColor = MaterialTheme.colorScheme.primary,
        selectedTrailingContentColor = MaterialTheme.colorScheme.primary,
    )

/**
 * One native Material 3 list item in Material's own metrics and type: leading
 * icon or avatar, a headline, an optional second line and trailing content.
 * With [onClick] the row is interactive (ripple, press state).
 */
@Composable
internal fun ZenListItem(
    headline: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
    supportingText: String? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    colors: ListItemColors = zenListItemColors(),
    /** Page titles and addresses: one line each, cut with an ellipsis. */
    singleLine: Boolean = false,
) {
    val maxLines = if (singleLine) 1 else Int.MAX_VALUE
    val overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip
    val label: @Composable () -> Unit = {
        Text(text = headline, maxLines = maxLines, overflow = overflow)
    }
    val supporting: (@Composable () -> Unit)? = supportingText?.let { line ->
        { Text(text = line, maxLines = maxLines, overflow = overflow) }
    }
    if (onClick != null) {
        ListItem(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            leadingContent = leadingContent,
            trailingContent = trailingContent,
            supportingContent = supporting,
            colors = colors,
            content = label,
        )
    } else {
        ListItem(
            modifier = modifier,
            enabled = enabled,
            leadingContent = leadingContent,
            trailingContent = trailingContent,
            supportingContent = supporting,
            colors = colors,
            content = label,
        )
    }
}

/**
 * A [ZenListItem] that flips a setting: the whole row is the target and the
 * native switch rides along on the right, with a checkmark in its thumb while
 * the setting is on.
 */
@Composable
internal fun ZenSwitchListItem(
    headline: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    /** A drawable mark instead of an [icon]; takes its place when given. */
    leadingContent: (@Composable () -> Unit)? = null,
    supportingText: String? = null,
) {
    ZenListItem(
        headline = headline,
        // One target for TalkBack: the row carries the label, the state and
        // the switch role; the switch itself only shows it.
        modifier = modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        },
        onClick = { onCheckedChange(!checked) },
        enabled = enabled,
        leadingContent = leadingContent ?: icon?.let { vector ->
            { Icon(imageVector = vector, contentDescription = null) }
        },
        supportingText = supportingText,
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                thumbContent = if (checked) {
                    {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            modifier = Modifier.size(SwitchDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
            )
        },
    )
}

/** The quiet trailing value of a row that opens a chooser. */
@Composable
internal fun ZenListValue(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // The value shares its trailing slot with the caret: a long one (a
        // source name, a language) truncates instead of running into it.
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
