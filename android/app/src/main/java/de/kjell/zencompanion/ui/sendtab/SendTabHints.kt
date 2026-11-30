package de.kjell.zencompanion.ui.sendtab

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.sync.ReceivedTab

/**
 * The short, non-blocking line after tabs arrive. A single sender is named;
 * several tabs from one sender say so; anything mixed or unnamed speaks of
 * "other devices".
 */
data class SendTabHint(
    @StringRes val message: Int,
    val count: Int = 0,
    val deviceName: String? = null,
) {
    @Composable
    fun text(): String = when (message) {
        R.string.send_tab_hint_one -> stringResource(message, deviceName.orEmpty())
        R.string.send_tab_hint_many -> stringResource(message, count, deviceName.orEmpty())
        R.string.send_tab_hint_many_other -> stringResource(message, count)
        else -> stringResource(message)
    }
}

object SendTabHints {
    fun forTabs(tabs: List<ReceivedTab>): SendTabHint? {
        if (tabs.isEmpty()) return null
        if (tabs.size == 1) {
            val name = tabs.first().fromDeviceName?.takeIf { it.isNotBlank() }
            return if (name == null) {
                SendTabHint(R.string.send_tab_hint_unknown)
            } else {
                SendTabHint(R.string.send_tab_hint_one, deviceName = name)
            }
        }
        val named = tabs.mapNotNull { it.fromDeviceName?.takeIf(String::isNotBlank) }.distinct()
        val allNamed = tabs.all { !it.fromDeviceName.isNullOrBlank() }
        return if (allNamed && named.size == 1) {
            SendTabHint(R.string.send_tab_hint_many, count = tabs.size, deviceName = named.single())
        } else {
            SendTabHint(R.string.send_tab_hint_many_other, count = tabs.size)
        }
    }
}

/** The arrival banner, styled like the browser's other floating notices. */
@Composable
fun SendTabHintBanner(hint: SendTabHint, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
        tonalElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Devices,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = hint.text(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
