package de.kjell.zencompanion

import de.kjell.zencompanion.sync.ReceivedTab
import de.kjell.zencompanion.sync.SendTabDevice
import de.kjell.zencompanion.sync.SendTabException
import de.kjell.zencompanion.sync.SendTabProvider
import de.kjell.zencompanion.ui.sendtab.SendTabHints
import de.kjell.zencompanion.ui.sendtab.SendTabReceiver
import de.kjell.zencompanion.ui.sendtab.SendToDeviceMenu
import de.kjell.zencompanion.ui.sendtab.SendToDeviceModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SendTabUiTests {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun tab(url: String, from: String? = null, index: Long = 1) =
        ReceivedTab(url = url, title = url, fromDeviceName = from, index = index)

    @Test
    fun hintNamesTheSingleSender() {
        val hint = SendTabHints.forTabs(listOf(tab("https://a.example/", "Zen on MacBook Pro")))
        assertEquals(R.string.send_tab_hint_one, hint?.message)
        assertEquals("Zen on MacBook Pro", hint?.deviceName)
    }

    @Test
    fun hintCountsSeveralPagesFromOneSender() {
        val hint = SendTabHints.forTabs(
            listOf(
                tab("https://a.example/", "Zen on MacBook Pro", 1),
                tab("https://b.example/", "Zen on MacBook Pro", 2),
            ),
        )
        assertEquals(R.string.send_tab_hint_many, hint?.message)
        assertEquals(2, hint?.count)
        assertEquals("Zen on MacBook Pro", hint?.deviceName)
    }

    @Test
    fun hintSaysOtherDevicesWhenSendersAreMixed() {
        val hint = SendTabHints.forTabs(
            listOf(
                tab("https://a.example/", "Zen on MacBook Pro", 1),
                tab("https://b.example/", "Firefox on Pixel", 2),
            ),
        )
        assertEquals(R.string.send_tab_hint_many_other, hint?.message)
        assertEquals(2, hint?.count)
    }

    @Test
    fun hintSaysAnotherDeviceWhenTheSenderIsUnknown() {
        val hint = SendTabHints.forTabs(listOf(tab("https://a.example/", null)))
        assertEquals(R.string.send_tab_hint_unknown, hint?.message)
        assertNull(hint?.deviceName)
        assertNull(SendTabHints.forTabs(emptyList()))
    }

    @Test
    fun receiveRegistersPollsAndDrainsInThatOrder() = runTest(mainDispatcherRule.testDispatcher) {
        val provider = FakeSendTabProvider(
            inbox = listOf(
                tab("https://first.example/", "Mac", 1),
                tab("https://second.example/", "Mac", 2),
            ),
        )
        val receiver = SendTabReceiver(provider)

        val tabs = receiver.poll()

        assertEquals(listOf("register", "receive", "drain"), provider.calls)
        // Every tab arrives, in the order the service reports them.
        assertEquals(listOf("https://first.example/", "https://second.example/"), tabs.map { it.url })
    }

    @Test
    fun aFailedPollStillDrainsTheInbox() = runTest(mainDispatcherRule.testDispatcher) {
        val provider = FakeSendTabProvider(
            inbox = listOf(tab("https://kept.example/", "Mac")),
            failReceive = true,
        )
        val receiver = SendTabReceiver(provider)

        assertEquals(listOf("https://kept.example/"), receiver.poll().map { it.url })
    }

    /**
     * The batch goes to the session the poll was started for, not to whoever
     * is signed in when it finishes.
     */
    @Test
    fun drainGetsTheSessionCapturedWhenThePollStarted() = runTest(mainDispatcherRule.testDispatcher) {
        val provider = FakeSendTabProvider(
            inbox = listOf(tab("https://a.example/", "Mac")),
            sessionHash = "session-before-the-poll",
            // The sign-in changes while receive() runs: the drain must still
            // get the session the poll was started for.
            sessionHashAfterReceive = "session-after-the-poll",
        )
        val receiver = SendTabReceiver(provider)

        receiver.poll()

        assertEquals(listOf("session-before-the-poll"), provider.drainedFor)
    }

    @Test
    fun menuRowHidesSignedOutPrivateAndNonHttp() {
        assertTrue(SendToDeviceMenu.isVisible(signedIn = true, isPrivate = false, url = "https://example.com/"))
        assertFalse(SendToDeviceMenu.isVisible(signedIn = false, isPrivate = false, url = "https://example.com/"))
        assertFalse(SendToDeviceMenu.isVisible(signedIn = true, isPrivate = true, url = "https://example.com/"))
        assertFalse(SendToDeviceMenu.isVisible(signedIn = true, isPrivate = false, url = "about:blank"))
        assertFalse(SendToDeviceMenu.isVisible(signedIn = true, isPrivate = false, url = null))
    }

    @Test
    fun oneSendPerTapAndTheSheetClosesAfterTheCheckmark() = runTest(mainDispatcherRule.testDispatcher) {
        val device = SendTabDevice(id = "mac", name = "Zen on MacBook Pro", type = "desktop", keysBlob = "")
        val provider = FakeSendTabProvider(devices = listOf(device))
        var finished = 0
        val model = SendToDeviceModel(
            provider = provider,
            url = "https://example.com/",
            title = "Example",
            scope = this,
            dispatcher = mainDispatcherRule.testDispatcher,
        )
        model.onFinished = { finished++ }
        model.start()
        advanceUntilIdle()
        assertEquals(SendToDeviceModel.Phase.LIST, model.state.value.phase)

        model.send(device)
        // A second tap while the first send runs is ignored.
        model.send(device)
        runCurrent()

        assertEquals(1, provider.sent.size)
        assertEquals(SendToDeviceModel.Phase.SENT, model.state.value.phase)
        assertEquals(device.id, model.state.value.sentDeviceId)
        assertEquals(0, finished)

        advanceUntilIdle()
        assertEquals(1, finished)
    }

    @Test
    fun aDeviceThatNeedsReconnectGetsItsOwnSentence() = runTest(mainDispatcherRule.testDispatcher) {
        val device = SendTabDevice(id = "mac", name = "Mac", type = "desktop", keysBlob = "")
        val provider = FakeSendTabProvider(
            devices = listOf(device),
            sendFailure = SendTabException.DeviceNeedsReconnect,
        )
        val model = SendToDeviceModel(
            provider = provider,
            url = "https://example.com/",
            title = "Example",
            scope = this,
            dispatcher = mainDispatcherRule.testDispatcher,
        )
        model.start()
        advanceUntilIdle()

        model.send(device)
        advanceUntilIdle()

        assertEquals(SendToDeviceModel.Phase.LIST, model.state.value.phase)
        assertEquals(R.string.send_tab_needs_reconnect, model.state.value.errorRes)
        assertNull(model.state.value.errorText)
    }
}

private class FakeSendTabProvider(
    var devices: List<SendTabDevice> = emptyList(),
    var inbox: List<ReceivedTab> = emptyList(),
    var failReceive: Boolean = false,
    var sendFailure: Exception? = null,
    var sessionHash: String? = "session-1",
    /** Applied inside receive(), as a sign-in landing mid-poll. */
    var sessionHashAfterReceive: String? = null,
) : SendTabProvider {

    val calls = mutableListOf<String>()
    val sent = mutableListOf<Pair<String, SendTabDevice>>()
    val drainedFor = mutableListOf<String?>()

    override suspend fun registerIfNeeded() {
        calls += "register"
    }

    override suspend fun devices(): List<SendTabDevice> {
        calls += "devices"
        return devices
    }

    override suspend fun send(url: String, title: String, to: SendTabDevice) {
        calls += "send"
        sendFailure?.let { throw it }
        sent += url to to
    }

    override suspend fun receive() {
        calls += "receive"
        sessionHashAfterReceive?.let { sessionHash = it }
        if (failReceive) throw SendTabException.Server("offline")
    }

    override suspend fun currentSessionHash(): String? = sessionHash

    override suspend fun drainInbox(sessionHash: String?): List<ReceivedTab> {
        calls += "drain"
        drainedFor += sessionHash
        return inbox.also { inbox = emptyList() }
    }

    override suspend fun reset(sessionHash: String?) {
        calls += "reset"
    }
}
