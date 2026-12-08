package de.kjell.zencompanion.ui.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Laptop
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Tablet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.sync.SendTabDevice
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.ui.sendtab.SendToDeviceModel
import de.kjell.zencompanion.ui.theme.ZenTheme
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenListGroup
import de.kjell.zencompanion.ui.theme.ZenListItem
import de.kjell.zencompanion.util.Haptics
import de.kjell.zencompanion.util.PageTitle

/**
 * The device list, in the system's own bottom sheet, over the page menu or the
 * share screen. The sheet keeps Material's drag handle and colours, so it is
 * dismissed the way every other sheet on the phone is: by the handle, the
 * scrim or back. Tapping a device sends the page; the row shows the send, then
 * a checkmark, and the sheet closes a moment later through [onSent].
 */
@Composable
fun SendToDeviceSheet(
    provider: SendTabProvider,
    url: String,
    title: String,
    onDismiss: () -> Unit,
    onSent: () -> Unit,
) {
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

    // The browser takes its colours from the page it shows; the sheet is
    // system chrome, so it takes the system's light or dark appearance.
    ZenTheme(darkTheme = isSystemInDarkTheme(), jumps = true) {
        ZenSheet(
            onDismiss = onDismiss,
            skipPartiallyExpanded = true,
            containerColor = LocalZenColors.current.grouped,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = SheetContentBottomSpacing),
            ) {
                Text(
                    text = stringResource(R.string.send_tab_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
                )
                Text(
                    text = PageTitle.headline(title, url),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp, bottom = 12.dp),
                )

                when (state.phase) {
                    SendToDeviceModel.Phase.LOADING -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 40.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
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
                        Column {
                            ZenListGroup(Modifier.padding(horizontal = 16.dp)) {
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
        singleLine = true,
        onClick = onSelect,
        enabled = enabled,
        leadingContent = { Icon(imageVector = deviceIcon(device.type), contentDescription = null) },
        trailingContent = when {
            sending -> {
                { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) }
            }
            sent -> {
                {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = stringResource(R.string.send_tab_sent),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            else -> null
        },
    )
}

/** The shape a row draws: the account's coarse device kind, as the device reports it. */
internal enum class SendTabDeviceKind { Tablet, Phone, Device, Laptop }

/**
 * Desktop devices get a laptop, phones and tablets their own shape, and a
 * device that states no kind gets the generic device rather than being
 * assumed to be a desktop.
 */
internal fun deviceKind(type: String): SendTabDeviceKind {
    val kind = type.lowercase()
    return when {
        kind.contains("tablet") -> SendTabDeviceKind.Tablet
        kind.contains("mobile") || kind.contains("phone") -> SendTabDeviceKind.Phone
        kind.isEmpty() -> SendTabDeviceKind.Device
        else -> SendTabDeviceKind.Laptop
    }
}

private fun deviceIcon(type: String): ImageVector = when (deviceKind(type)) {
    SendTabDeviceKind.Tablet -> Icons.Outlined.Tablet
    SendTabDeviceKind.Phone -> Icons.Outlined.Smartphone
    SendTabDeviceKind.Device -> Icons.Outlined.Devices
    SendTabDeviceKind.Laptop -> Icons.Outlined.Laptop
}

@Composable
private fun SendTabStatus(
    title: String,
    detail: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null) {
            TextButton(
                onClick = onAction,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Text(actionLabel)
            }
        }
    }
}
