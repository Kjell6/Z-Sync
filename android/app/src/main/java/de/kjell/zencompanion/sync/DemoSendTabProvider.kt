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

    override suspend fun drainInbox(sessionHash: String?): List<ReceivedTab> = emptyList()

    override suspend fun currentSessionHash(): String? = null

    override suspend fun reset(sessionHash: String?) = Unit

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
 * so entering or leaving demo mode needs no rewiring.
 *
 * There is one real [SendTabService] per process, however many callers ask:
 * its mutex is what keeps the spaces screen and the share sheet from polling
 * the same command stream at once. It is built lazily: signed out, nothing
 * touches secure storage.
 */
object SendTabProviders {
    private val demo = DemoSendTabProvider()

    @Volatile
    private var realService: SendTabProvider? = null

    private fun real(context: Context): SendTabProvider {
        realService?.let { return it }
        return synchronized(this) {
            realService ?: SendTabService.create(context.applicationContext).also { realService = it }
        }
    }

    fun create(context: Context): SendTabProvider {
        val app = context.applicationContext
        return object : SendTabProvider {
            private fun current(): SendTabProvider =
                if (AccountStore.isDemo(app)) demo else real(app)

            override suspend fun registerIfNeeded() = current().registerIfNeeded()
            override suspend fun devices(): List<SendTabDevice> = current().devices()
            override suspend fun send(url: String, title: String, to: SendTabDevice) =
                current().send(url, title, to)
            override suspend fun receive() = current().receive()
            override suspend fun drainInbox(sessionHash: String?): List<ReceivedTab> =
                current().drainInbox(sessionHash)
            override suspend fun currentSessionHash(): String? = current().currentSessionHash()
            override suspend fun reset(sessionHash: String?) = current().reset(sessionHash)
        }
    }
}
