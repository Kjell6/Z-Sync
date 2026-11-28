package de.kjell.zencompanion.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Tablet
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.sync.SendTabDevice
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.ui.sendtab.SendToDeviceModel
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.ui.theme.ZenLoadingIndicator
import de.kjell.zencompanion.util.Haptics
import de.kjell.zencompanion.util.PageTitle

/**
 * The device list, in a bottom sheet, over the page menu or the share screen.
 * Tapping a device sends the page; the row shows the send, then a checkmark,
 * and the sheet closes a moment later through [onSent].
 */
@Composable
fun SendToDeviceSheet(
    provider: SendTabProvider,
    url: String,
    title: String,
    onDismiss: () -> Unit,
    onSent: () -> Unit,
) {
    val colors = LocalZenColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val model = remember(provider, url) {
        SendToDeviceModel(provider = provider, url = url, title = title, scope = scope)
    }
    val state by model.state.collectAsState()
    val latestOnSent by rememberUpdatedState(onSent)

    DisposableEffect(model) {
        model.onFinished = { latestOnSent() }
        onDispose { model.onFinished = {} }
    }
    LaunchedEffect(model) { model.start() }
    LaunchedEffect(state.phase) {
        if (state.phase == SendToDeviceModel.Phase.SENT) {
            Haptics.perform(context, Haptics.Kind.CONFIRM)
        }
    }

    ZenSheet(
        onDismiss = onDismiss,
        skipPartiallyExpanded = true,
        containerColor = colors.background,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.background)
                .padding(bottom = SheetContentBottomSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = SheetContentTopSpacing, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.send_tab_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.ink,
                    )
                    Text(
                        text = PageTitle.headline(title, url),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.ink62,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = onDismiss, shapes = IconButtonDefaults.shapes()) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.common_close),
                        tint = colors.ink,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            when (state.phase) {
                SendToDeviceModel.Phase.LOADING -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ZenLoadingIndicator(color = colors.coral, modifier = Modifier.size(36.dp))
                }

                SendToDeviceModel.Phase.ERROR -> SendTabStatus(
                    title = stringResource(R.string.send_tab_error_title),
                    detail = state.errorText
                        ?: state.errorRes?.let { stringResource(it) }
                        ?: stringResource(R.string.error_generic),
                    actionLabel = stringResource(R.string.send_tab_retry),
                    onAction = model::retry,
                )

                SendToDeviceModel.Phase.EMPTY -> SendTabStatus(
                    title = stringResource(R.string.send_tab_empty),
                    detail = stringResource(R.string.send_tab_empty_detail),
                )

                SendToDeviceModel.Phase.LIST,
                SendToDeviceModel.Phase.SENDING,
                SendToDeviceModel.Phase.SENT,
                -> {
                    ZenListGroup(Modifier.padding(horizontal = 20.dp)) {
                        state.devices.forEach { device ->
                            DeviceRow(
                                device = device,
                                sending = state.sendingDeviceId == device.id,
                                sent = state.sentDeviceId == device.id,
                                enabled = state.phase == SendToDeviceModel.Phase.LIST,
                                onSelect = { model.send(device) },
                            )
                        }
                    }
                    val failure = state.errorText ?: state.errorRes?.let { stringResource(it) }
                    if (failure != null) {
                        Text(
                            text = failure,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceRow(
    device: SendTabDevice,
    sending: Boolean,
    sent: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    ZenListItem(
        headline = device.name,
        // Stacked rows round off at the ends of their group.
        singleLine = true,
        onClick = if (enabled) onSelect else null,
        leadingContent = {
            Icon(
                imageVector = deviceIcon(device.type),
                contentDescription = null,
                modifier = Modifier.size(24.dp),
            )
        },
        trailingContent = when {
            sending -> {
                { ZenLoadingIndicator(modifier = Modifier.size(18.dp)) }
            }
            sent -> {
                { Icon(Icons.Outlined.Check, contentDescription = stringResource(R.string.send_tab_sent)) }
            }
            else -> null
        },
    )
}

/** Desktop devices get a laptop, phones and tablets their own shape. */
private fun deviceIcon(type: String): ImageVector {
    val kind = type.lowercase()
    return when {
        kind.contains("tablet") -> Icons.Outlined.Tablet
        kind.contains("mobile") || kind.contains("phone") -> Icons.Outlined.Smartphone
        kind.isEmpty() -> Icons.Outlined.Devices
        else -> Icons.Outlined.Laptop
    }
}

@Composable
private fun SendTabStatus(
    title: String,
    detail: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    val colors = LocalZenColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            textAlign = TextAlign.Center,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.ink62,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null) {
            Button(
                onClick = onAction,
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.ink,
                    contentColor = colors.paper,
                ),
                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp),
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
