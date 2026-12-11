package de.kjell.zencompanion.data

import android.content.Context
import de.kjell.zencompanion.util.PageTitle
import de.kjell.zencompanion.util.moveOver
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * One page open on this phone. Pages stay open like in any browser, and on
 * disk, until they are closed or run out of their lifetime unused. They never
 * enter Zen's data.
 */
data class OpenPage(
    val id: String,
    /** Empty for a new page nothing has loaded in yet. */
    val url: String,
    val title: String,
    /** When the page was saved to stay; null until then. */
    val keptAt: Long? = null,
    val lastUsedAt: Long,
    /** A space's own tab: it stays only once the user browses away. */
    val openedFromSpace: Boolean = false,
    /** The page a link opened this one from. Back returns there. */
    val openerId: String? = null,
    /** The address saved from this page into a space. */
    val pinnedUrl: String? = null,
    /**
     * The WebView profile of a private page: no history, and website data of
     * its own that no other page sees. Null for a normal page. A private page
     * stays like any other.
     */
    val privateProfile: String? = null,
    /**
     * The page's own zoom, 1.0 = 100%. A page keeps it for its lifetime, so it
     * is saved with the page and read back on a restart. Null for a page from
     * a build that stored only the Settings level: it starts at the reader's
     * setting, as a new page does.
     */
    val zoom: Float? = null,
    /**
     * Whether this page asks for the desktop version of a site. A page keeps
     * its own choice for its lifetime, so it is saved with the page and read
     * back on a restart. Null for a page from a build that stored only the
     * Settings default: it starts at the reader's setting, as a new page does.
     */
    val desktop: Boolean? = null,
) {
    val isKept: Boolean get() = keptAt != null
    val isPrivate: Boolean get() = privateProfile != null
}

/**
 * How long a page stays once the user has left it. A month by default. The
 * entries are in the Settings menu's order, shortest first.
 */
enum class KeptPageLifetime(val storageValue: String, val millis: Long?) {
    TWELVE_HOURS("twelve_hours", 43_200_000L),
    DAY("day", 86_400_000L),
    THREE_DAYS("three_days", 3 * 86_400_000L),
    WEEK("week", 7 * 86_400_000L),
    MONTH("month", 30 * 86_400_000L),
    NEVER("never", null),
    ;

    companion object {
        fun fromStorage(value: String?): KeptPageLifetime =
            entries.firstOrNull { it.storageValue == value } ?: MONTH
    }
}

/** What ending a browser session does with a page. */
enum class LeaveAction { UPDATE, KEEP, DISCARD }

object KeptPagesPolicy {
    /**
     * A page that stays takes its latest address. A page is not kept when there
     * is nothing worth reopening (no web address, a failed load), when it was
     * just pinned into a space, or when it is a space's tab that was opened and
     * left without browsing away from it.
     */
    fun onLeave(
        isKept: Boolean,
        url: String,
        failed: Boolean,
        pinnedHere: Boolean,
        openedFromSpace: Boolean,
        browsedAway: Boolean,
    ): LeaveAction {
        if (isKept) return LeaveAction.UPDATE
        if (!isWebAddress(url)) return LeaveAction.DISCARD
        if (failed || pinnedHere) return LeaveAction.DISCARD
        if (openedFromSpace && !browsedAway) return LeaveAction.DISCARD
        return LeaveAction.KEEP
    }

    fun isWebAddress(url: String): Boolean {
        val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
        return scheme == "http" || scheme == "https"
    }
}

/**
 * Every page open on this phone, the one on screen and what stays on disk.
 *
 * Kept pages live under [dir] as one JSON file plus a picture and a history
 * file per page. They belong to the phone and not to the account, so signing
 * out keeps them. The app's backup rules leave them out.
 * The store knows nothing about WebViews; `BrowserPages` holds those.
 */
class OpenPagesStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
    /**
     * Where a page that closes leaves its address for the archive. Injected in
     * tests, which never write the reader's own list.
     */
    private val recordClosedPage: (url: String?, title: String?, reason: ClosedPageReason, at: Long) -> Unit =
        ClosedPages::record,
) {
    private val _pages = MutableStateFlow(read())
    private val _activeId = MutableStateFlow<String?>(null)

    /** Oldest first; new pages join at the end, or right after their opener. */
    val pages: StateFlow<List<OpenPage>> = _pages

    /** The page on screen; null while the browser is closed. */
    val activeId: StateFlow<String?> = _activeId

    /** Told about every page that ended, so its WebView can go too. */
    var onPageRemoved: (String) -> Unit = {}

    fun page(id: String): OpenPage? = _pages.value.firstOrNull { it.id == id }

    /**
     * The page that was on screen last, or null with no saved pages. The page
     * in use is marked as the newest as the app goes to the background.
     */
    fun lastUsedPage(): OpenPage? = _pages.value.maxByOrNull { it.lastUsedAt }

    private val _switchingOrder = MutableStateFlow<List<String>?>(null)

    /** Page ids in the order the address bar swipes through, while switching. */
    val switchingOrder: StateFlow<List<String>?> = _switchingOrder

    /**
     * Least recently used first, the page on screen last: the order of the
     * deck, where further right is more recent, as with the running apps.
     */
    fun recencyOrder(): List<OpenPage> {
        val active = _activeId.value
        return _pages.value.filter { it.id != active }.sortedBy { it.lastUsedAt } +
            _pages.value.filter { it.id == active }
    }

    /**
     * The order the deck and the address bar share. It holds still while the
     * user is switching, so swiping back lands on the page just left and a
     * page swiped to does not jump to the front of the deck yet.
     */
    fun deckOrder(): List<OpenPage> {
        val frozen = _switchingOrder.value ?: return recencyOrder()
        return frozen.mapNotNull(::page) + _pages.value.filter { it.id !in frozen }
    }

    /**
     * The pages either side of the active one, for the address bar swipe: the
     * same neighbours the deck shows it between.
     */
    fun neighbours(): Pair<OpenPage?, OpenPage?> {
        val ordered = deckOrder()
        val index = ordered.indexOfFirst { it.id == _activeId.value }
        if (index < 0) return null to null
        return ordered.getOrNull(index - 1) to ordered.getOrNull(index + 1)
    }

    /** A swipe started: the order stays as it is until the user settles. */
    fun beginSwitching() {
        if (_switchingOrder.value == null) _switchingOrder.value = recencyOrder().map { it.id }
    }

    /** The user settled on a page, or chose one in the deck: it is the current one. */
    fun releaseSwitchingOrder() {
        _switchingOrder.value = null
    }

    /** A new page turns private or back, before anything has loaded in it. */
    fun setPrivate(id: String, privateProfile: String?) {
        _pages.value = _pages.value.map { if (it.id == id) it.copy(privateProfile = privateProfile) else it }
    }

    /** The profiles the open private pages use. */
    fun privateProfiles(): Set<String> = _pages.value.mapNotNull { it.privateProfile }.toSet()

    /**
     * Opens a new page and puts it on screen. With [activates] false it only
     * joins the pages, right of its opener in a held swipe order, for the
     * browser to slide over to.
     */
    fun open(
        url: String,
        title: String = "",
        openedFromSpace: Boolean = false,
        openerId: String? = null,
        privateProfile: String? = null,
        activates: Boolean = true,
    ): OpenPage {
        val page = OpenPage(
            privateProfile = privateProfile,
            id = UUID.randomUUID().toString(),
            url = url,
            title = title,
            lastUsedAt = now(),
            openedFromSpace = openedFromSpace,
            openerId = openerId,
        )
        // The page it replaces on screen was in use until now.
        val previous = _activeId.value
        val pages = if (activates) {
            _pages.value.map { if (it.id == previous) it.copy(lastUsedAt = page.lastUsedAt) else it }
        } else {
            _pages.value
        }
        val after = pages.indexOfFirst { it.id == openerId }
        _pages.value = if (after >= 0) {
            pages.subList(0, after + 1) + page + pages.subList(after + 1, pages.size)
        } else {
            pages + page
        }
        if (activates) {
            _activeId.value = page.id
        } else {
            _switchingOrder.value?.let { order ->
                val at = order.indexOf(openerId)
                if (at >= 0) _switchingOrder.value = order.take(at + 1) + page.id + order.drop(at + 1)
            }
        }
        return page
    }

    /** Puts a page on screen. */
    fun activate(id: String) {
        if (page(id) == null) return
        val at = now()
        val previous = _activeId.value
        change { pages ->
            pages.map { if (it.id == id || it.id == previous) it.copy(lastUsedAt = at) else it }
        }
        _activeId.value = id
    }

    /** Puts a page where another one is. The swipe follows the same order. */
    fun move(id: String, onto: String) {
        if (id == onto) return
        val pages = _pages.value.toMutableList()
        val from = pages.indexOfFirst { it.id == id }
        val to = pages.indexOfFirst { it.id == onto }
        if (from < 0 || to < 0) return
        pages.add(to, pages.removeAt(from))
        change { pages }
    }

    /** The page moved on. A blank title or address keeps the one it had. */
    fun update(id: String, url: String, title: String) {
        val current = page(id) ?: return
        val next = current.copy(url = url.ifEmpty { current.url }, title = title.ifBlank { current.title })
        if (next == current) return
        if (current.isKept) {
            change { pages -> pages.map { if (it.id == id) next else it } }
        } else {
            _pages.value = _pages.value.map { if (it.id == id) next else it }
        }
    }

    /**
     * The page's own zoom changed, or is set as the page is made. It stays with
     * the page: a kept page writes it out at once, so a restart brings it back.
     */
    fun updateZoom(id: String, zoom: Float) {
        val current = page(id) ?: return
        if (current.zoom == zoom) return
        val next = current.copy(zoom = zoom)
        if (current.isKept) {
            change { pages -> pages.map { if (it.id == id) next else it } }
        } else {
            _pages.value = _pages.value.map { if (it.id == id) next else it }
        }
    }

    /**
     * The page's own desktop choice changed, or is set as the page is made. It
     * stays with the page: a kept page writes it out at once, so a restart
     * brings it back instead of the Settings default.
     */
    fun updateDesktop(id: String, desktop: Boolean) {
        val current = page(id) ?: return
        if (current.desktop == desktop) return
        val next = current.copy(desktop = desktop)
        if (current.isKept) {
            change { pages -> pages.map { if (it.id == id) next else it } }
        } else {
            _pages.value = _pages.value.map { if (it.id == id) next else it }
        }
    }

    private fun keep(id: String) {
        val at = now()
        change { pages -> pages.map { if (it.id == id) it.copy(keptAt = at) else it } }
    }

    /** A page pinned into a space stops staying on its own, here. */
    private fun release(id: String) {
        change { pages -> pages.map { if (it.id == id) it.copy(keptAt = null) else it } }
        removeFiles(id)
    }

    /** A save from this page started: it does not stay as an open page too. */
    /** The write failed: the page never reached the space and stays its own. */
    fun unmarkPinned(id: String) {
        _pages.value = _pages.value.map { if (it.id == id) it.copy(pinnedUrl = null) else it }
    }

    /** The app is leaving with this page on screen: it counts as used now. */
    fun markActiveUsed() {
        val id = _activeId.value ?: return
        val at = now()
        change { pages -> pages.map { if (it.id == id) it.copy(lastUsedAt = at) else it } }
    }

    fun markPinned(id: String, url: String) {
        _pages.value = _pages.value.map { if (it.id == id) it.copy(pinnedUrl = url) else it }
    }

    /** Pinned, the page belongs to the space. A page that moved on stays what it was. */
    fun pinned(id: String, url: String, sameDocument: (String, String) -> Boolean) {
        val page = page(id) ?: return
        if (!page.isKept || !sameDocument(url, page.url)) return
        // Still on screen, it stays if the user browses on from here.
        if (id == _activeId.value) release(id) else discard(id)
    }

    /**
     * Ends a page the reader closed: the menu, the card thrown away, the last
     * one of a close-all, `window.close()`. Back on screen comes the page that
     * opened it, otherwise the one used last. Returns the page now on screen.
     */
    fun close(id: String): String? = end(id, ClosedPageReason.MANUAL)

    /**
     * Ends a page that did not close: one that moved into a space, or a new
     * tab nothing was ever loaded in. Neither belongs in the archive.
     */
    fun discard(id: String): String? = end(id, reason = null)

    /** Ends a page the browser let go of itself, which the archive keeps too. */
    private fun closeByItself(id: String) {
        end(id, ClosedPageReason.AUTOMATIC)
    }

    /**
     * Takes a page off the list, after writing it down when [reason] asks for
     * it. The page is written down while its address and title are still
     * there, before its files go.
     */
    private fun end(id: String, reason: ClosedPageReason?): String? {
        val pages = _pages.value
        val index = pages.indexOfFirst { it.id == id }
        if (index < 0) return _activeId.value
        val page = pages[index]
        recordClosed(page, reason)
        val rest = pages.filterNot { it.id == id }
            .map { if (it.openerId == id) it.copy(openerId = page.openerId) else it }
        change { rest }
        removeFiles(id)
        onPageRemoved(id)
        if (_activeId.value == id) {
            // The deck runs by recency: the page used last comes back.
            val next = rest.firstOrNull { it.id == page.openerId } ?: rest.maxByOrNull { it.lastUsedAt }
            _activeId.value = null
            next?.let { activate(it.id) }
        }
        return _activeId.value
    }

    /** Ends every page. */
    fun closeAll() {
        // Every page the reader closed, written down before any of them goes.
        for (page in _pages.value) recordClosed(page, ClosedPageReason.MANUAL)
        val ids = _pages.value.map { it.id }
        _pages.value = emptyList()
        _activeId.value = null
        dir.deleteRecursively()
        ids.forEach(onPageRemoved)
    }

    /**
     * Saves the pages that stay. [leaving] answers what the
     * store cannot know about a page: whether it failed and has history.
     */
    fun promote(leaving: (OpenPage) -> PageExit) {
        for (page in _pages.value) promote(page, leaving(page))
    }

    /** One page, as soon as it has loaded: the app can end without saying so. */
    fun promote(id: String, leaving: (OpenPage) -> PageExit) {
        val page = page(id) ?: return
        promote(page, leaving(page))
    }

    private fun promote(page: OpenPage, exit: PageExit) {
        val action = KeptPagesPolicy.onLeave(
            isKept = page.isKept,
            url = page.url,
            failed = exit.failed,
            pinnedHere = exit.pinnedHere,
            openedFromSpace = page.openedFromSpace,
            browsedAway = exit.browsedAway,
        )
        if (action == LeaveAction.KEEP) keep(page.id)
    }

    /** The browser is closing: what nothing loaded in, a failed page and a space's untouched tab go. */
    fun endSession(leaving: (OpenPage) -> PageExit) {
        // What each page looked like as it left, asked once: the archive's
        // answer and the keep decision read the same moment.
        val exits = _pages.value.associate { it.id to leaving(it) }
        for (page in _pages.value) promote(page, exits.getValue(page.id))
        val at = now()
        val onScreen = _activeId.value
        val gone = _pages.value.filterNot { it.isKept }
        _activeId.value = null
        change { pages ->
            // Only what was in use: the others keep counting down.
            val staying = pages.filter { it.isKept }
            val ids = staying.map { it.id }.toSet()
            staying.map {
                it.copy(
                    lastUsedAt = if (it.id == onScreen) at else it.lastUsedAt,
                    // A page's way back ends with the page it led to.
                    openerId = it.openerId?.takeIf { opener -> opener in ids },
                )
            }
        }
        gone.forEach {
            recordDiscarded(it, exits.getValue(it.id))
            removeFiles(it.id)
            onPageRemoved(it.id)
        }
    }

    /**
     * Pages past the chosen lifetime close by themselves. The page on
     * screen is in use, so it is never one of them.
     */
    fun closeExpired(lifetime: KeptPageLifetime) {
        val span = lifetime.millis ?: return
        val deadline = now() - span
        _pages.value
            .filter { it.isKept && it.id != _activeId.value && it.lastUsedAt <= deadline }
            .forEach { closeByItself(it.id) }
    }

    /**
     * Writes a page down for the archive, before it is gone. A private page is
     * never written down, and only a web address is worth reopening.
     */
    private fun recordClosed(page: OpenPage, reason: ClosedPageReason?) {
        if (reason == null || page.isPrivate) return
        val address = page.url.ifEmpty { null }
        recordClosedPage(address, PageTitle.usable(page.title, address), reason, now())
    }

    /**
     * A page the browser does not carry into its next session: there was
     * nothing worth reopening. A page that moved into a space has not closed,
     * so it is left out.
     */
    private fun recordDiscarded(page: OpenPage, exit: PageExit) {
        if (exit.pinnedHere) return
        if (page.openedFromSpace && !exit.browsedAway) return
        if (exit.failed) return
        recordClosed(page, ClosedPageReason.AUTOMATIC)
    }

    fun snapshotFile(id: String): File = File(dir, "$id.jpg")

    fun historyFile(id: String): File = File(dir, "$id.state")

    private fun removeFiles(id: String) {
        snapshotFile(id).delete()
        historyFile(id).delete()
    }

    private fun change(transform: (List<OpenPage>) -> List<OpenPage>) {
        synchronized(this) {
            val next = transform(_pages.value)
            _pages.value = next
            dir.mkdirs()
            val temp = File(dir, "$FILE_NAME.tmp")
            // A full disk must not take the app down: the list in memory still
            // holds and the next write tries again.
            val written = runCatching {
                temp.writeText(encode(persisted(next)))
                temp.moveOver(File(dir, FILE_NAME))
            }.getOrDefault(false)
            if (!written) temp.delete()
        }
    }

    private fun read(): List<OpenPage> {
        val file = File(dir, FILE_NAME)
        if (!file.exists()) return emptyList()
        // A damaged file loses the list, not the app.
        return runCatching { decode(file.readText()) }.getOrDefault(emptyList())
    }

    /** What the store cannot know about a page that is being left. */
    data class PageExit(val failed: Boolean, val pinnedHere: Boolean, val browsedAway: Boolean)

    companion object {
        private const val FILE_NAME = "pages.json"

        @Volatile private var shared: OpenPagesStore? = null

        fun shared(context: Context): OpenPagesStore =
            shared ?: synchronized(this) {
                shared ?: OpenPagesStore(File(context.applicationContext.noBackupFilesDir, "open_pages"))
                    .also { shared = it }
            }

        internal fun encode(pages: List<OpenPage>): String {
            val array = JSONArray()
            for (page in pages) {
                val item = JSONObject()
                    .put("id", page.id)
                    .put("url", page.url)
                    .put("title", page.title)
                    .put("keptAt", page.keptAt)
                    .put("lastUsedAt", page.lastUsedAt)
                    .put("privateProfile", page.privateProfile)
                // Absent for a page that never had one of its own: it starts
                // at the reader's Settings level when it comes back.
                page.zoom?.let { item.put("zoom", it) }
                // Same for the page's own desktop choice: absent means the
                // reader's Settings default starts it.
                page.desktop?.let { item.put("desktop", it) }
                array.put(item)
            }
            return array.toString()
        }

        /** What a restart brings back: pages that stay, and only with an address to open. */
        internal fun persisted(pages: List<OpenPage>): List<OpenPage> =
            pages.filter { it.isKept && it.url.isNotEmpty() }

        internal fun decode(raw: String): List<OpenPage> {
            val array = JSONArray(raw)
            // A page without an address is only a new tab: it is never put
            // back, however it reached the file.
            return (0 until array.length()).mapNotNull { index ->
                val item = array.getJSONObject(index)
                val url = item.getString("url")
                if (url.isEmpty()) return@mapNotNull null
                OpenPage(
                    id = item.getString("id"),
                    url = url,
                    title = item.optString("title"),
                    keptAt = item.getLong("keptAt"),
                    lastUsedAt = item.getLong("lastUsedAt"),
                    privateProfile = item.optString("privateProfile").ifEmpty {
                        // Written before each private page had a profile of its own.
                        if (item.optBoolean("isPrivate")) "private-" + item.getString("id") else null
                    },
                    // Written before pages kept a zoom of their own: there is
                    // none to restore, so the reader's setting starts it.
                    zoom = if (item.has("zoom") && !item.isNull("zoom")) {
                        item.optDouble("zoom").takeIf { !it.isNaN() }?.toFloat()
                    } else {
                        null
                    },
                    // Written before pages kept a desktop choice of their own:
                    // there is none to restore, so the reader's setting starts it.
                    desktop = if (item.has("desktop") && !item.isNull("desktop")) {
                        item.optBoolean("desktop")
                    } else {
                        null
                    },
                )
            }
        }
    }
}
