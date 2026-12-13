package de.kjell.zencompanion.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.motion.DampingSharePicker
import de.kjell.zencompanion.ui.motion.StiffnessSharePicker
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenMenu
import de.kjell.zencompanion.ui.theme.ZenMenuCheck
import de.kjell.zencompanion.ui.theme.ZenMenuGroup
import de.kjell.zencompanion.ui.theme.ZenMenuGroupGap
import de.kjell.zencompanion.ui.theme.ZenMenuItem
import de.kjell.zencompanion.ui.theme.ZenSelectableMenuItem
import de.kjell.zencompanion.ui.theme.liftBorder
import de.kjell.zencompanion.ui.theme.zenMenuItemColors

/** Capsule (fully-rounded pill) used by the share-style trigger. */
private val Capsule = RoundedCornerShape(50)

/**
 * Pre-unification share-screen appearance (port of the iOS
 * PinDestinationMenuButton): a capsule trigger showing the current
 * destination, spaces on top, then a "Pin to Folder…" item that opens a
 * nested menu with per-space groups where folders appear as indented
 * plain-text rows.
 */
@Composable
internal fun ShareCapsulePicker(
    spaces: List<ZenSpaces.ZenSpace>,
    selected: PinDestination?,
    isSpaceMenuOpen: Boolean,
    isFolderMenuOpen: Boolean,
    onSelect: (PinDestination) -> Unit,
    onSpaceMenuOpenChange: (Boolean) -> Unit,
    onFolderMenuOpenChange: (Boolean) -> Unit,
    onMenuWillOpen: () -> Unit,
    onMenuDidDismiss: () -> Unit,
    modifier: Modifier,
    hideFolders: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LocalZenColors.current
    Box(modifier) {
        FilledTonalButton(
            onClick = {
                onMenuWillOpen()
                onSpaceMenuOpenChange(true)
            },
            enabled = enabled,
            // Material's own medium tonal button: its height, padding and
            // colours, nothing hand-made.
            contentPadding = ButtonDefaults.MediumContentPadding,
            modifier = Modifier
                .padding(top = 28.dp)
                .heightIn(min = ButtonDefaults.MediumContainerHeight),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Changing destinations animates with spring (+ CLOCK_TICK haptic).
                AnimatedContent(
                    targetState = selected,
                    transitionSpec = {
                        val spec = androidx.compose.animation.core.spring<Float>(
                            dampingRatio = DampingSharePicker,
                            stiffness = StiffnessSharePicker,
                        )
                        (fadeIn(spec) + scaleIn(initialScale = 0.96f, animationSpec = spec))
                            .togetherWith(fadeOut(spec))
                    },
                    label = "pickerContent",
                ) { target ->
                    val current = spaces.firstOrNull { it.id == target?.spaceId }
                    val label = current?.let { PinDestinationModel.displayName(destination = target!!, space = it) }
                        ?: stringResource(R.string.share_workspace)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            target?.hasFolder == true -> {
                                Box(
                                    Modifier.size(ButtonDefaults.MediumIconSize),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.ic_folder),
                                        contentDescription = null,
                                        colorFilter = ColorFilter.tint(colors.ink),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            !current?.icon.isNullOrEmpty() -> {
                                ZenIconView(icon = current?.icon, size = ButtonDefaults.MediumIconSize)
                            }
                            else -> {
                                Box(
                                    Modifier
                                        .size(6.5.dp)
                                        .background(colors.ink85, CircleShape),
                                )
                            }
                        }
                        Spacer(Modifier.width(ButtonDefaults.MediumIconSpacing))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(ButtonDefaults.MediumIconSpacing))
                        // Material's own drop-down mark for a menu button.
                        Icon(
                            imageVector = Icons.Filled.ArrowDropDown,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.MediumIconSize),
                        )
                    }
                }
            }
        }

        ZenMenu(
            expanded = isSpaceMenuOpen,
            onDismissRequest = {
                onSpaceMenuOpenChange(false)
                onMenuDidDismiss()
            },
        ) {
            // Main level: the spaces (tap = pin to the space root), then the
            // folder submenu entry in its own group.
            val groupCount = if (hideFolders) 1 else 2
            ZenMenuGroup(index = 0, count = groupCount) {
                spaces.forEachIndexed { index, space ->
                    val isSelected = space.id == selected?.spaceId && selected?.hasFolder != true
                    ZenSelectableMenuItem(
                        selected = isSelected,
                        onClick = {
                            onSpaceMenuOpenChange(false)
                            onSelect(PinDestination(spaceId = space.id))
                        },
                        text = {
                            Text(
                                text = space.name.ifEmpty { stringResource(R.string.share_workspace) },
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        },
                        index = index,
                        count = spaces.size,
                        leadingIcon = {
                            SpaceMenuIcon(icon = space.icon)
                        },
                        trailingContent = if (isSelected) ({ ZenMenuCheck() }) else null,
                    )
                }
            }

            if (!hideFolders) {
                ZenMenuGroupGap()
                ZenMenuGroup(index = 1, count = groupCount) {
                    ZenMenuItem(
                        text = {
                            Text(
                                text = stringResource(R.string.pin_folder_menu),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        },
                        onClick = {
                            // Close the main menu and open the folder menu as a
                            // SIBLING popup (same trigger anchor). A popup nested
                            // inside another popup's content positions itself at
                            // the window corner and gets clipped.
                            onSpaceMenuOpenChange(false)
                            onFolderMenuOpenChange(true)
                        },
                        index = 0,
                        count = 1,
                        leadingIcon = {
                            Image(
                                painter = painterResource(R.drawable.ic_folder_badge_plus),
                                contentDescription = null,
                                colorFilter = ColorFilter.tint(colors.ink),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        colors = zenMenuItemColors(iconColor = colors.ink),
                    )
                }
            }
        }

        // Folder submenu — sibling of the main menu, anchored to the same
        // trigger capsule. NOT nested inside the main menu's popup.
        ZenMenu(
            expanded = isFolderMenuOpen,
            onDismissRequest = {
                onFolderMenuOpenChange(false)
                onMenuDidDismiss()
            },
        ) {
            val spaceGroups = spaces.mapNotNull { space ->
                PinDestinationModel.folderEntries(space)
                    .takeIf { it.isNotEmpty() }
                    ?.let { space to it }
            }
            spaceGroups.forEachIndexed { groupIndex, (space, entries) ->
                if (groupIndex > 0) ZenMenuGroupGap()
                ZenMenuGroup(index = groupIndex, count = spaceGroups.size) {
                    // Space header: picks the space root. The selection
                    // marker lives only in the main menu, so this row carries
                    // no checkmark here.
                    ZenSelectableMenuItem(
                        selected = false,
                        onClick = {
                            onFolderMenuOpenChange(false)
                            onSelect(PinDestination(spaceId = space.id))
                        },
                        text = {
                            Text(
                                text = space.name.ifEmpty { stringResource(R.string.share_workspace) },
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        },
                        index = 0,
                        count = entries.size + 1,
                        leadingIcon = {
                            SpaceMenuIcon(icon = space.icon)
                        },
                    )
                    // Folders as indented plain-text rows, outer folders
                    // before their nested children. Depth + 1 because even
                    // top-level folders indent one level relative to the
                    // space header row.
                    entries.forEachIndexed { index, entry ->
                        val indent = "\u2003\u2003".repeat(entry.depth + 1)
                        val entryName = entry.name.ifEmpty { stringResource(R.string.tabs_folder) }
                        val isSelected = space.id == selected?.spaceId &&
                            selected?.folderId == entry.folderId
                        ZenSelectableMenuItem(
                            selected = isSelected,
                            onClick = {
                                onFolderMenuOpenChange(false)
                                onSelect(PinDestination(spaceId = space.id, folderId = entry.folderId))
                            },
                            text = {
                                Text(
                                    text = indent + entryName,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            },
                            index = index + 1,
                            count = entries.size + 1,
                            trailingContent = if (isSelected) ({ ZenMenuCheck() }) else null,
                        )
                    }
                }
            }
        }
    }
}

/** Menu row leading icon: the space icon, or the plain dot of an icon-less space. */
@Composable
private fun SpaceMenuIcon(icon: String?) {
    if (!icon.isNullOrEmpty()) {
        ZenIconView(icon = icon, size = 24.dp)
    } else {
        Box(
            Modifier
                .size(6.5.dp)
                .background(LocalZenColors.current.ink85, CircleShape),
        )
    }
}
