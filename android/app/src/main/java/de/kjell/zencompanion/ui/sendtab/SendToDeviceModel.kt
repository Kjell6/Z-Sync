package de.kjell.zencompanion.ui.sendtab

import androidx.annotation.StringRes
import de.kjell.zencompanion.R
import de.kjell.zencompanion.sync.SendTabDevice
import de.kjell.zencompanion.sync.SendTabException
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.util.FriendlyError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Whether the page menu offers "Send to Device": only for a signed-in account
 * (demo included), on an http(s) page, and never in private browsing.
 */
object SendToDeviceMenu {
    fun isVisible(signedIn: Boolean, isPrivate: Boolean, url: String?): Boolean =
        signedIn && !isPrivate && isWebAddress(url)

    fun isWebAddress(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val scheme = runCatching { java.net.URI(url).scheme }.getOrNull()?.lowercase()
        return scheme == "http" || scheme == "https"
    }
}

/**
 * The device list's state machine, shared by the page menu's sheet and the
 * share screen. One send at a time: taps are ignored while a send is in
 * flight and after it succeeded, and the sheet closes a moment after the
 * checkmark appears ([onFinished]).
 */
class SendToDeviceModel(
    private val provider: SendTabProvider,
    private val url: String,
    private val title: String,
    private val scope: CoroutineScope,
    private val closeDelayMs: Long = 900L,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    enum class Phase { LOADING, LIST, EMPTY, ERROR, SENDING, SENT }

    data class State(
        val phase: Phase = Phase.LOADING,
        val devices: List<SendTabDevice> = emptyList(),
        /** The row a send is running for. */
        val sendingDeviceId: String? = null,
        /** The row that received the checkmark. */
        val sentDeviceId: String? = null,
        /** Server/session wording, shown as-is when short. */
        val errorText: String? = null,
        @StringRes val errorRes: Int? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** Called once the success checkmark has been shown long enough. */
    var onFinished: () -> Unit = {}

    private var loading = false
    private var started = false

    /** Starts the first load once, after the sheet is on screen. */
    fun start() {
        if (started) return
        started = true
        load()
    }

    fun load() {
        if (loading) return
        loading = true
        _state.value = State(phase = Phase.LOADING)
        scope.launch(dispatcher) {
            try {
                val devices = provider.devices()
                _state.value = State(
                    phase = if (devices.isEmpty()) Phase.EMPTY else Phase.LIST,
                    devices = devices,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.value = State(
                    phase = Phase.ERROR,
                    errorRes = errorRes(e),
                    errorText = errorText(e),
                )
            } finally {
                loading = false
            }
        }
    }

    fun retry() = load()

    fun send(device: SendTabDevice) {
        val current = _state.value
        if (current.phase != Phase.LIST) return
        if (current.devices.none { it.id == device.id }) return
        _state.value = current.copy(
            phase = Phase.SENDING,
            sendingDeviceId = device.id,
            sentDeviceId = null,
            errorRes = null,
            errorText = null,
        )
        scope.launch(dispatcher) {
            try {
                provider.send(url, title, device)
                _state.value = _state.value.copy(
                    phase = Phase.SENT,
                    sendingDeviceId = null,
                    sentDeviceId = device.id,
                    errorRes = null,
                    errorText = null,
                )
                delay(closeDelayMs)
                onFinished()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    phase = Phase.LIST,
                    sendingDeviceId = null,
                    sentDeviceId = null,
                    errorRes = errorRes(e),
                    errorText = errorText(e),
                )
            }
        }
    }

    /** A device that needs a fresh sign-in gets the reader-facing sentence. */
    @StringRes
    private fun errorRes(error: Exception): Int? = when (error) {
        is SendTabException.DeviceNeedsReconnect -> R.string.send_tab_needs_reconnect
        is SendTabException -> null
        else -> FriendlyError.messageRes(error)
    }

    private fun errorText(error: Exception): String? =
        (error as? SendTabException)
            ?.takeUnless { it === SendTabException.DeviceNeedsReconnect }
            ?.message
}
