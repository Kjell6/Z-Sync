package de.kjell.zencompanion.ui.sendtab

import de.kjell.zencompanion.sync.ReceivedTab
import de.kjell.zencompanion.sync.SendTabProvider
import kotlinx.coroutines.CancellationException

/**
 * Collects tabs other devices sent while the app was away. Registration and
 * the poll are best effort: a failed one still drains whatever the inbox
 * already holds, and nothing is surfaced to the reader. Only the inbox is
 * taken, so a tab is never dropped because a later step failed.
 */
class SendTabReceiver(private val provider: SendTabProvider) {
    suspend fun poll(): List<ReceivedTab> {
        // The session this poll runs for, captured before it starts: the batch
        // is only handed to the account that asked for it, so a sign-in that
        // replaced this one in the meantime never opens tabs polled for it.
        val session = try {
            provider.currentSessionHash()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        try {
            provider.registerIfNeeded()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Silent: the app just won't show up in Zen until a later try.
        }
        try {
            provider.receive()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Silent: offline or a rejected session; the next resume tries again.
        }
        return try {
            provider.drainInbox(session)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * One poll's arrivals. [generation] is the account generation at poll time:
 * the screen opens a batch only while it still matches, so tabs polled for an
 * account that signed out in the meantime never reach the browser.
 */
data class ReceivedTabs(val generation: Int, val tabs: List<ReceivedTab>)
