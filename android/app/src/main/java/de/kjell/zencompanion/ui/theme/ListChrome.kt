package de.kjell.zencompanion.ui.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The corner of one grouped card: the Settings-app radius iOS uses
 * (`groupedCornerRadius`, a 26 point continuous corner), shared by every
 * sub-page so a settings group, a history day and a downloads list all round
 * off the same way. Compose has no continuous corner, so this is the plain
 * 26 dp arc: same radius, same silhouette at this size.
 */
internal val ZenListCardCorner: Dp = 26.dp

/** [ZenListCardCorner] as a shape, for cards built by hand out of rows. */
internal val ZenListCardShape: Shape = RoundedCornerShape(ZenListCardCorner)

/**
 * One settings-style row: iOS `SettingsRow` keeps a 54 point floor and 11
 * points of breathing room above and below, so a row grows with a second line
 * instead of squeezing it.
 */
private val ZenListRowMinHeight: Dp = 54.dp
private val ZenListRowVerticalPadding: Dp = 11.dp

/**
 * The app's grouped list: one rounded card per section holding native
 * Material 3 list items. The card is the opaque cell fill, flat on the grouped
 * page: no rim and no shadow, so its own white block is the only edge. The
 * items are transparent, so the native press morph and ripple read on top of
 * that fill.
 */
@Composable
internal fun ZenListGroup(
    modifier: Modifier = Modifier,
    shape: Shape = ZenListCardShape,
    content: @Composable ColumnScope.() -> Unit,
) {
    val zen = LocalZenColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = zen.cell,
    ) {
        Column(content = content)
    }
}

/**
 * Transparent list item colors so a row sits on its [ZenListGroup] instead of
 * painting a second surface over it. Headlines are ink, everything else is the
 * quieter ink the rest of the app uses for icons and supporting lines.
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
 * One native Material 3 list item row: leading icon or avatar, a headline, an
 * optional second line and optional trailing content (a value, a chevron, a
 * switch, a button). With [onClick] the row gets Material's press morph and
 * ripple; without it the row is read-only.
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
    /** Page titles and addresses: one line each, cut with an ellipsis, so a
     * row keeps its height and its leading icon stays centred. */
    singleLine: Boolean = false,
) {
    val maxLines = if (singleLine) 1 else Int.MAX_VALUE
    val overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip
    // iOS rows: 11 points of breathing room and a 54 point floor, so a
    // subtitle line grows the row instead of squeezing it.
    val layoutDirection = LocalLayoutDirection.current
    val rowPadding = PaddingValues(
        start = ListItemDefaults.ContentPadding.calculateStartPadding(layoutDirection),
        top = ZenListRowVerticalPadding,
        end = ListItemDefaults.ContentPadding.calculateEndPadding(layoutDirection),
        bottom = ZenListRowVerticalPadding,
    )
    val rowModifier = modifier.heightIn(min = ZenListRowMinHeight)
    val label: @Composable () -> Unit = {
        Text(
            text = headline,
            style = ZenType.rounded(16, FontWeight.Medium),
            maxLines = maxLines,
            overflow = overflow,
        )
    }
    val supporting: (@Composable () -> Unit)? = supportingText?.let { line ->
        {
            Text(
                text = line,
                style = ZenType.rounded(12, FontWeight.Normal),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = maxLines,
                overflow = overflow,
            )
        }
    }
    if (onClick != null) {
        ListItem(
            onClick = onClick,
            modifier = rowModifier,
            enabled = enabled,
            leadingContent = leadingContent,
            trailingContent = trailingContent,
            supportingContent = supporting,
            colors = colors,
            contentPadding = rowPadding,
            content = label,
        )
    } else {
        ListItem(
            modifier = rowModifier,
            enabled = enabled,
            leadingContent = leadingContent,
            trailingContent = trailingContent,
            supportingContent = supporting,
            colors = colors,
            contentPadding = rowPadding,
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
            { Icon(imageVector = vector, contentDescription = null, modifier = Modifier.size(22.dp)) }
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
