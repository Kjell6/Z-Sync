package de.kjell.zencompanion.sync

import android.content.Context
import de.kjell.zencompanion.data.AccountStore
import kotlinx.coroutines.delay

/**
 * Demo mode's Send Tab: a fixed pair of devices, a send that takes a moment,
 * and an empty inbox. No network, no storage, no account.
 */
class DemoSendTabProvider(
    private val sendDelayMs: Long = 600L,
) : SendTabProvider {

    override suspend fun registerIfNeeded() = Unit

    override suspend fun devices(): List<SendTabDevice> = DEMO_DEVICES

    override suspend fun send(url: String, title: String, to: SendTabDevice) {
        delay(sendDelayMs)
    }

    override suspend fun receive() = Unit

    override suspend fun drainInbox(): List<ReceivedTab> = emptyList()

    override suspend fun reset() = Unit

    companion object {
        val DEMO_DEVICES = listOf(
            SendTabDevice(id = "demo-mac", name = "Zen on MacBook Pro", type = "desktop", keysBlob = ""),
            SendTabDevice(id = "demo-pixel", name = "Firefox on Pixel", type = "mobile", keysBlob = ""),
        )
    }
}

/**
 * The Send Tab provider the app uses: the real service, or the demo stand-in
 * while a sample-data account is signed in. The choice is read on every call,
 * so entering or leaving demo mode needs no rewiring. The real service is
 * built lazily: signed out, nothing touches secure storage.
 */
object SendTabProviders {

    fun create(context: Context): SendTabProvider {
        val app = context.applicationContext
        val demo = DemoSendTabProvider()
        val real by lazy { SendTabService.create(app) }
        return object : SendTabProvider {
            private fun current(): SendTabProvider =
                if (AccountStore.isDemo(app)) demo else real

            override suspend fun registerIfNeeded() = current().registerIfNeeded()
            override suspend fun devices(): List<SendTabDevice> = current().devices()
            override suspend fun send(url: String, title: String, to: SendTabDevice) =
                current().send(url, title, to)
            override suspend fun receive() = current().receive()
            override suspend fun drainInbox(): List<ReceivedTab> = current().drainInbox()
            override suspend fun reset() = current().reset()
        }
    }
}
