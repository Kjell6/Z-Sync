package de.kjell.zencompanion.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.data.SearchEssential
import de.kjell.zencompanion.data.SearchEssentialsSource
import de.kjell.zencompanion.data.SearchEssentialsStore
import de.kjell.zencompanion.data.ZenEssentialsContainer
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.components.SearchEssentialsGrid
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenListValue
import de.kjell.zencompanion.ui.theme.ZenSwitchListItem

/**
 * Essentials: the tiles above the address field while a search starts.
 * Whether they show, a preview (or, for the custom set, the editor), and
 * where they come from. Same page as iOS's `EssentialsSettingsPage`.
 */
@Composable
internal fun SettingsEssentialsBody(
    snapshot: ZenSpaces.ZenSnapshot,
    signedIn: Boolean,
) {
    val context = LocalContext.current
    remember { SearchEssentialsStore.load(context) }
    val state by SearchEssentialsStore.state.collectAsState()
    val source = state.source(signedIn)
    val containers = remember(snapshot) { SearchEssentialsStore.containers(snapshot) }

    var adding by remember { mutableStateOf(false) }
    var invalidAddress by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<SearchEssential?>(null) }

    if (adding) {
        AddEssentialDialog(
            onDismiss = { adding = false },
            onAdd = { address, name ->
                adding = false
                if (!SearchEssentialsStore.addCustomTyped(context, address, name)) invalidAddress = true
            },
        )
    }
    if (invalidAddress) {
        AlertDialog(
            onDismissRequest = { invalidAddress = false },
            title = { Text(stringResource(R.string.essentials_invalid_address)) },
            text = { Text(stringResource(R.string.essentials_invalid_address_message)) },
            confirmButton = {
                TextButton(onClick = { invalidAddress = false }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.common_done))
                }
            },
        )
    }
    renaming?.let { essential ->
        RenameEssentialDialog(
            initial = essential.title,
            onDismiss = { renaming = null },
            onRename = { name ->
                renaming = null
                essential.customId?.let { SearchEssentialsStore.renameCustom(context, it, name) }
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ZenListGroup {
                ZenSwitchListItem(
                    headline = stringResource(R.string.essentials_show_in_search),
                    icon = Icons.Outlined.Search,
                    checked = state.enabled,
                    onCheckedChange = { SearchEssentialsStore.setEnabled(context, it) },
                )
            }
            Footnote(stringResource(R.string.essentials_show_in_search_footer))
        }

        if (state.enabled) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionLabel(
                    stringResource(
                        if (source == SearchEssentialsSource.CUSTOM) R.string.essentials_edit else R.string.essentials_preview,
                    ),
                )
                Preview(
                    tiles = state.previewTiles(source, snapshot),
                    editable = source == SearchEssentialsSource.CUSTOM,
                    canAdd = !state.isFull,
                    onAdd = { adding = true },
                    onRename = { renaming = it },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsSectionLabel(stringResource(R.string.essentials_source))
                ZenListGroup {
                    SourceRow(
                        title = stringResource(R.string.essentials_source_custom),
                        icon = Icons.Outlined.GridView,
                        selected = source == SearchEssentialsSource.CUSTOM,
                        enabled = true,
                        onClick = { SearchEssentialsStore.setSource(context, SearchEssentialsSource.CUSTOM) },
                    )
                    SourceRow(
                        title = stringResource(R.string.essentials_source_zen),
                        icon = Icons.Outlined.Sync,
                        selected = source == SearchEssentialsSource.ZEN,
                        enabled = signedIn,
                        onClick = { SearchEssentialsStore.setSource(context, SearchEssentialsSource.ZEN) },
                    )
                    if (source == SearchEssentialsSource.ZEN && containers.isNotEmpty()) {
                        ContainerRow(
                            containers = containers,
                            selected = state.resolvedContainer(snapshot),
                            onSelect = { SearchEssentialsStore.setContainer(context, it) },
                        )
                    }
                }
                Footnote(
                    stringResource(
                        when {
                            !signedIn -> R.string.essentials_source_footer_signed_out
                            source == SearchEssentialsSource.CUSTOM -> R.string.essentials_source_footer_custom
                            else -> R.string.essentials_source_footer_zen
                        },
                    ),
                )
            }
        }
    }
}

/**
 * The tiles as the search layer shows them, over a field like the address
 * bar's. The custom set adds the "+" tile and its long-press menu.
 */
@Composable
private fun Preview(
    tiles: List<SearchEssential>,
    editable: Boolean,
    canAdd: Boolean,
    onAdd: () -> Unit,
    onRename: (SearchEssential) -> Unit,
) {
    val context = LocalContext.current
    val zen = LocalZenColors.current
    ZenListGroup {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!editable && tiles.isEmpty()) {
                Text(
                    text = stringResource(R.string.essentials_zen_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            } else {
                SearchEssentialsGrid(
                    essentials = tiles,
                    tileHeight = 46.dp,
                    showsAddTile = editable && canAdd,
                    onAdd = onAdd,
                    onRemove = if (editable) {
                        { essential -> essential.customId?.let { SearchEssentialsStore.removeCustom(context, it) } }
                    } else {
                        null
                    },
                    onRename = if (editable) onRename else null,
                    onMove = if (editable) {
                        { essential, offset ->
                            essential.customId?.let { SearchEssentialsStore.moveCustom(context, it, offset) }
                        }
                    } else {
                        null
                    },
                )
            }
            // A stand-in for the address field the tiles sit above.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(zen.ink.copy(alpha = if (zen.isDark) 0.07f else 0.05f), CircleShape)
                    .padding(horizontal = 12.dp),
            ) {
                Icon(
                    Icons.Outlined.Search,
                    contentDescription = null,
                    tint = zen.ink.copy(alpha = 0.38f),
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.browser_search_placeholder),
                    style = MaterialTheme.typography.bodySmall,
                    color = zen.ink.copy(alpha = 0.38f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SourceRow(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    ZenListItem(
        headline = title,
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics { this.selected = selected },
        leadingContent = { Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp)) },
        trailingContent = if (selected) {
            {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            null
        },
    )
}

/**
 * Only while Zen keeps its essentials per container: which container's set
 * the row shows. Zen syncs no container names, so each one is named after
 * the spaces that use it.
 */
@Composable
private fun ContainerRow(
    containers: List<ZenEssentialsContainer>,
    selected: String,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val defaultName = stringResource(R.string.essentials_container_default)
    fun nameOf(container: ZenEssentialsContainer) = container.spaceNames ?: defaultName
    Box(Modifier.fillMaxWidth()) {
        ZenListItem(
            headline = stringResource(R.string.essentials_container),
            onClick = { open = true },
            leadingContent = { Icon(Icons.Outlined.Layers, contentDescription = null, modifier = Modifier.size(22.dp)) },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZenListValue(containers.firstOrNull { it.key == selected }?.let(::nameOf) ?: defaultName)
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            },
        )
        Box(Modifier.align(Alignment.TopEnd)) {
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                containers.forEach { container ->
                    DropdownMenuItem(
                        text = { Text(nameOf(container)) },
                        onClick = {
                            open = false
                            onSelect(container.key)
                        },
                        trailingIcon = if (container.key == selected) {
                            { Icon(Icons.Outlined.Check, contentDescription = null) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AddEssentialDialog(onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var address by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.essentials_add_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text(stringResource(R.string.essentials_address_placeholder)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.essentials_name_placeholder)) },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onAdd(address, name) },
                enabled = address.isNotBlank(),
                shapes = ButtonDefaults.shapes(),
            ) { Text(stringResource(R.string.essentials_add_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun RenameEssentialDialog(initial: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tabs_rename_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { onRename(name) }, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.tabs_rename))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun Footnote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}
