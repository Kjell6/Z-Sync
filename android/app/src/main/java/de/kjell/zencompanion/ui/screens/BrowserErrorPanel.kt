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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GppMaybe
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.NoEncryption
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import de.kjell.zencompanion.ui.theme.ZenEmptyState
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
    /**
     * Only a certificate error and a site with no HTTPS offer a way past,
     * after a confirmation.
     */
    onVisitAnyway: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zen = LocalZenColors.current
    var confirmingVisit by remember { mutableStateOf(false) }
    // The panel covers the web view, so it takes the page's pull to refresh
    // over: a pull retries the failed address. Its content scrolls inside
    // a box of the panel's own height, so the pull has something to drag.
    PullToRefreshBox(
        isRefreshing = isLoading,
        onRefresh = onRetry,
        modifier = modifier
            .fillMaxSize()
            .background(zen.background),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val height = maxHeight
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().height(height)) {
                    // The offline page is one plain sentence, as the system
                    // browser draws it. It retries by itself once the network
                    // returns.
                    if (error == BrowserPageError.OFFLINE) {
                        OfflineErrorText(onRetry)
                    } else {
                        // Any other page that can't load is an empty state:
                        // a glyph, a title and a line. Reload is the address
                        // bar's, or a pull. A certificate error alone leaves
                        // the reader a quiet way past it.
                        ZenEmptyState(
                            title = error.title(host),
                            message = error.message(host),
                            icon = error.icon(),
                            action = when (error) {
                                BrowserPageError.INSECURE -> {
                                    {
                                        TextButton(onClick = { confirmingVisit = true }) {
                                            Text(stringResource(R.string.browser_error_insecure_visit_anyway))
                                        }
                                    }
                                }
                                BrowserPageError.HTTPS_UNAVAILABLE -> {
                                    {
                                        TextButton(onClick = { confirmingVisit = true }) {
                                            Text(stringResource(R.string.browser_error_https_unavailable_action))
                                        }
                                    }
                                }
                                else -> null
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirmingVisit && (error == BrowserPageError.INSECURE || error == BrowserPageError.HTTPS_UNAVAILABLE)) {
        val noHttps = error == BrowserPageError.HTTPS_UNAVAILABLE
        AlertDialog(
            onDismissRequest = { confirmingVisit = false },
            title = {
                Text(
                    stringResource(
                        if (noHttps) {
                            R.string.browser_error_https_unavailable_confirm_title
                        } else {
                            R.string.browser_error_insecure_confirm_title
                        },
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (noHttps) {
                            R.string.browser_error_https_unavailable_confirm_message
                        } else {
                            R.string.browser_error_insecure_message
                        },
                        host,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingVisit = false
                        onVisitAnyway()
                    },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        stringResource(
                            if (noHttps) {
                                R.string.browser_error_https_unavailable_confirm_button
                            } else {
                                R.string.browser_error_insecure_confirm_button
                            },
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingVisit = false }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

/**
 * The offline page: one sentence of plain grey system type, centred a fifth
 * of the way down the page. No glyph, no button; the caller retries by
 * itself once the network returns.
 */
@Composable
private fun OfflineErrorText(onRetry: () -> Unit) {
    val zen = LocalZenColors.current
    RetryWhenOnline(onRetry)
    BoxWithConstraints(Modifier.fillMaxSize()) {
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

private fun BrowserPageError.icon() = when (this) {
    BrowserPageError.OFFLINE -> Icons.Outlined.WifiOff
    BrowserPageError.HOST_NOT_FOUND -> Icons.Outlined.Language
    BrowserPageError.NOT_RESPONDING -> Icons.Outlined.Schedule
    BrowserPageError.INSECURE -> Icons.Outlined.GppMaybe
    BrowserPageError.HTTPS_UNAVAILABLE -> Icons.Outlined.NoEncryption
    BrowserPageError.CRASHED -> Icons.Outlined.ErrorOutline
}

@Composable
private fun BrowserPageError.title(host: String) = when (this) {
    // Offline renders [OfflineErrorText] alone; kept for an exhaustive when.
    BrowserPageError.OFFLINE -> stringResource(R.string.browser_error_offline_text)
    BrowserPageError.HOST_NOT_FOUND -> stringResource(R.string.browser_error_host_not_found_title, host)
    BrowserPageError.NOT_RESPONDING -> stringResource(R.string.browser_error_not_responding_title, host)
    BrowserPageError.INSECURE -> stringResource(R.string.browser_error_insecure_title)
    BrowserPageError.HTTPS_UNAVAILABLE -> stringResource(R.string.browser_error_https_unavailable_title, host)
    BrowserPageError.CRASHED -> stringResource(R.string.browser_error_crashed_title)
}

@Composable
private fun BrowserPageError.message(host: String) = when (this) {
    BrowserPageError.OFFLINE -> stringResource(R.string.browser_error_offline_text)
    BrowserPageError.HOST_NOT_FOUND -> stringResource(R.string.browser_error_host_not_found_message)
    BrowserPageError.NOT_RESPONDING -> stringResource(R.string.browser_error_not_responding_message)
    BrowserPageError.INSECURE -> stringResource(R.string.browser_error_insecure_message, host)
    BrowserPageError.HTTPS_UNAVAILABLE -> stringResource(R.string.browser_error_https_unavailable_message)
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
