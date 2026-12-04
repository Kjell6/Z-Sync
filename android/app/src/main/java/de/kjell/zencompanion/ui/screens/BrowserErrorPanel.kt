package de.kjell.zencompanion.ui.screens

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.kjell.zencompanion.R
import de.kjell.zencompanion.ui.theme.LocalZenColors
import de.kjell.zencompanion.ui.theme.ZenLoadingIndicator
import de.kjell.zencompanion.ui.theme.liftCard
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Covers the web view when a page can't load. The address bar and the
 * footer stay, so a typo can be fixed in place. Offline waits for the
 * network to come back and then retries once by itself.
 */
@Composable
internal fun BrowserErrorPanel(
    error: BrowserPageError,
    host: String,
    isLoading: Boolean,
    onRetry: () -> Unit,
    onSearch: () -> Unit,
    /** Null while Z-Sync is the default browser: it would only open here again. */
    onOpenExternally: (() -> Unit)?,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    // The offline page is one plain sentence, as the system browser draws it:
    // no glyph, no button, no waiting row. It retries by itself once the
    // network returns.
    if (error == BrowserPageError.OFFLINE) {
        OfflineErrorText(onRetry, modifier)
        return
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(zen.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .padding(start = 32.dp, end = 32.dp, top = 72.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .liftCard(RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = error.icon(),
                    contentDescription = null,
                    tint = if (error == BrowserPageError.INSECURE) MaterialTheme.colorScheme.error else zen.ink,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = error.title(host),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = zen.ink,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = error.message(host),
                style = MaterialTheme.typography.bodyMedium,
                color = zen.ink60,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            when (error) {
                // Offline draws [OfflineErrorText] instead, which has no actions.
                BrowserPageError.OFFLINE -> Unit
                BrowserPageError.HOST_NOT_FOUND -> {
                    PrimaryButton(stringResource(R.string.browser_error_search_for, host), isLoading, onSearch)
                    SecondaryButton(stringResource(R.string.browser_error_try_again), onRetry)
                }
                BrowserPageError.NOT_RESPONDING -> {
                    PrimaryButton(stringResource(R.string.browser_error_try_again), isLoading, onRetry)
                    onOpenExternally?.let {
                        SecondaryButton(stringResource(R.string.browser_open_in_browser), it)
                    }
                }
                BrowserPageError.INSECURE ->
                    PrimaryButton(stringResource(R.string.browser_error_go_back), isLoading = false, onLeave)
                BrowserPageError.CRASHED ->
                    PrimaryButton(stringResource(R.string.browser_error_reload), isLoading, onRetry)
            }
        }
    }
}

/**
 * The offline page: one sentence of plain grey system type, centred a fifth
 * of the way down the page. No glyph, no button; the caller retries by
 * itself once the network returns.
 */
@Composable
private fun OfflineErrorText(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val zen = LocalZenColors.current
    RetryWhenOnline(onRetry)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(zen.background),
    ) {
        // The middle of the sentence sits at 20% of the page height, as on iOS.
        val centre = maxHeight * 0.2f
        val density = LocalDensity.current
        var textHeight by remember { mutableStateOf(0.dp) }
        Text(
            text = stringResource(R.string.browser_error_offline_text),
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Normal,
            color = zen.ink60,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = centre - textHeight / 2)
                .widthIn(max = 484.dp)
                .padding(horizontal = 32.dp)
                .onSizeChanged { textHeight = with(density) { it.height.toDp() } },
        )
    }
}

@Composable
private fun PrimaryButton(label: String, isLoading: Boolean, onClick: () -> Unit) {
    val zen = LocalZenColors.current
    Button(
        onClick = onClick,
        enabled = !isLoading,
        shapes = ButtonDefaults.shapes(shape = CircleShape),
        colors = ButtonDefaults.buttonColors(
            containerColor = zen.ink,
            contentColor = zen.paper,
            disabledContainerColor = zen.ink,
            disabledContentColor = zen.paper,
        ),
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (isLoading) Color.Transparent else zen.paper,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            if (isLoading) {
                ZenLoadingIndicator(
                    modifier = Modifier.size(18.dp),
                    color = zen.paper,
                )
            }
        }
    }
}

@Composable
private fun SecondaryButton(label: String, onClick: () -> Unit) {
    val zen = LocalZenColors.current
    TextButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(
            text = label,
            color = zen.ink,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

private fun BrowserPageError.icon() = when (this) {
    BrowserPageError.OFFLINE -> Icons.Outlined.WifiOff
    BrowserPageError.HOST_NOT_FOUND -> Icons.Outlined.Language
    BrowserPageError.NOT_RESPONDING -> Icons.Outlined.Schedule
    BrowserPageError.INSECURE -> Icons.Outlined.GppMaybe
    BrowserPageError.CRASHED -> Icons.Outlined.ErrorOutline
}

@Composable
private fun BrowserPageError.title(host: String) = when (this) {
    // Offline renders [OfflineErrorText] alone; kept for an exhaustive when.
    BrowserPageError.OFFLINE -> stringResource(R.string.browser_error_offline_text)
    BrowserPageError.HOST_NOT_FOUND -> stringResource(R.string.browser_error_host_not_found_title, host)
    BrowserPageError.NOT_RESPONDING -> stringResource(R.string.browser_error_not_responding_title, host)
    BrowserPageError.INSECURE -> stringResource(R.string.browser_error_insecure_title)
    BrowserPageError.CRASHED -> stringResource(R.string.browser_error_crashed_title)
}

@Composable
private fun BrowserPageError.message(host: String) = when (this) {
    BrowserPageError.OFFLINE -> stringResource(R.string.browser_error_offline_text)
    BrowserPageError.HOST_NOT_FOUND -> stringResource(R.string.browser_error_host_not_found_message)
    BrowserPageError.NOT_RESPONDING -> stringResource(R.string.browser_error_not_responding_message)
    BrowserPageError.INSECURE -> stringResource(R.string.browser_error_insecure_message, host)
    BrowserPageError.CRASHED -> stringResource(R.string.browser_error_crashed_message)
}

/**
 * True when Wi-Fi, mobile data or another real network reached the
 * internet. VPNs don't count: Android marks a VPN as validated even after
 * the network under it is gone, so with Tailscale or similar on, airplane
 * mode would read as online.
 */
internal fun hasValidatedNetwork(manager: ConnectivityManager?): Boolean {
    manager ?: return false
    // allNetworks answers right away. Its replacement, a network callback,
    // reports asynchronously, too late for a load that just failed.
    @Suppress("DEPRECATION")
    return manager.allNetworks.any { network ->
        val capabilities = manager.getNetworkCapabilities(network) ?: return@any false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
    }
}

/**
 * Calls [onOnline] once a network reaches the internet, including when it
 * came back before the panel appeared. VPNs don't count, as in
 * [hasValidatedNetwork]. No loop: the panel only shows offline while there
 * is no such network.
 */
@Composable
private fun RetryWhenOnline(onOnline: () -> Unit) {
    val context = LocalContext.current
    val retry by rememberUpdatedState(onOnline)
    DisposableEffect(Unit) {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val main = Handler(Looper.getMainLooper())
        val pending = AtomicBoolean(true)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (pending.get()) {
                    // Re-checked on the main thread: the panel may have gone
                    // (new page, Go back) after this was posted.
                    main.post { if (pending.getAndSet(false)) retry() }
                }
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .build()
        manager?.registerNetworkCallback(request, callback)
        onDispose {
            pending.set(false)
            manager?.unregisterNetworkCallback(callback)
        }
    }
}
