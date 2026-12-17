package de.kjell.zencompanion.data

import de.kjell.zencompanion.sync.BookmarkNode
import de.kjell.zencompanion.sync.BookmarkNodeKind
import de.kjell.zencompanion.sync.BookmarkSaveResult
import de.kjell.zencompanion.sync.BookmarkUrl
import de.kjell.zencompanion.sync.SyncError
import de.kjell.zencompanion.sync.SyncedActivityService
import de.kjell.zencompanion.sync.ZenSpaces
import java.util.Date
import java.util.UUID

/**
 * Bundled sample workspaces, tabs, and history for App Review demonstration
 * mode. Same screens as a live Mozilla account; no network to Firefox Sync.
 * Port of `Shared/DemoCatalog.swift`.
 */
object DemoCatalog {
    val account = AccountStore.AccountSnapshot(
        email = "sample@zencompanion.demo",
        uid = "demo",
        sessionTokenHex = "00".repeat(32),
        kBHex = "00".repeat(32),
        isDemo = true,
    )

    val snapshot: ZenSpaces.ZenSnapshot
        get() = ZenSpaces.ZenSnapshot(
            spaces = listOf(work, personal, reading),
            essentials = mapOf(
                "demo-container-work" to workEssentials,
                "demo-container-personal" to personalEssentials,
                "demo-container-reading" to readingEssentials,
            ),
            fetchedAtMillis = System.currentTimeMillis(),
            // The catalog contains normal tabs, so normal-tab syncing is on.
            normalTabsCapability = ZenSpaces.NormalTabsCapability.ENABLED,
        )

    val activity: SyncedActivityService.Activity
        get() = SyncedActivityService.Activity(history = history)

    /** In-memory Zen bookmarks for the demo source (see [DemoBookmarks]). */
    val bookmarks = DemoBookmarks()

    private val work = ZenSpaces.ZenSpace(
        id = "demo-space-work",
        name = "Work",
        icon = "briefcase",
        containerGuid = "demo-container-work",
        theme = ZenSpaces.ZenSpaceTheme.fromGradientColors(listOf("#1B3A4B", "#2E6B6B"), opacity = 0.85),
        pinned = listOf(
            ZenSpaces.ZenItem.Tab(tab("demo-tab-github", "https://github.com", "GitHub")),
            ZenSpaces.ZenItem.Tab(tab("demo-tab-mdn", "https://developer.mozilla.org", "MDN Web Docs")),
            ZenSpaces.ZenItem.Split(
                ZenSpaces.ZenSplit(
                    id = "demo-split-docs",
                    gridType = "vsep",
                    tabs = listOf(
                        tab("demo-tab-html", "https://developer.mozilla.org/en-US/docs/Web/HTML", "HTML"),
                        tab("demo-tab-css", "https://developer.mozilla.org/en-US/docs/Web/CSS", "CSS"),
                    ),
                ),
            ),
            ZenSpaces.ZenItem.Folder(
                ZenSpaces.ZenFolder(
                    id = "demo-folder-tickets",
                    name = "Tickets",
                    icon = "ticket",
                    tabs = listOf(
                        tab("demo-tab-bugzilla", "https://bugzilla.mozilla.org", "Bugzilla"),
                        tab("demo-tab-issues", "https://example.com", "Project issues"),
                    ),
                ),
            ),
        ),
        tabs = listOf(
            ZenSpaces.ZenItem.Tab(tab("demo-normal-hn", "https://news.ycombinator.com", "Hacker News")),
            ZenSpaces.ZenItem.Split(
                ZenSpaces.ZenSplit(
                    id = "demo-normal-split",
                    gridType = "vsep",
                    tabs = listOf(
                        tab("demo-normal-blog", "https://example.com/blog", "Blog"),
                        tab("demo-normal-trending", "https://github.com/trending", "Trending on GitHub"),
                    ),
                ),
            ),
        ),
    )

    /**
     * The private space the store screenshots show, telling a story with a
     * hint of a move: furnishing a new apartment, with design and furniture sites.
     * A warm theme that stays clear of the screenshots' green background.
     */
    private val personal = ZenSpaces.ZenSpace(
        id = "demo-space-personal",
        name = "Personal",
        icon = "leaf",
        containerGuid = "demo-container-personal",
        theme = ZenSpaces.ZenSpaceTheme.fromGradientColors(listOf("#F6E7D8", "#EDB596"), opacity = 0.85),
        pinned = listOf(
            ZenSpaces.ZenItem.Tab(tab("demo-tab-personal-chatgpt", "https://chatgpt.com", "ChatGPT")),
            ZenSpaces.ZenItem.Tab(tab("demo-tab-personal-docs", "https://docs.google.com/document/u/0/", "Google Docs")),
            ZenSpaces.ZenItem.Folder(
                ZenSpaces.ZenFolder(
                    id = "demo-folder-apartment",
                    name = "New apartment",
                    icon = "key",
                    tabs = listOf(
                        tab("demo-tab-apartment-checklist", "https://docs.google.com/document/d/moving-checklist", "Moving checklist"),
                        tab("demo-tab-apartment-lounge", "https://www.vitra.com/en-un/product/details/lounge-chair", "Lounge Chair | Vitra"),
                        tab("demo-tab-apartment-ph5", "https://www.louispoulsen.com/en/c/indoor-lighting/pendants/ph-5", "PH 5 | Louis Poulsen"),
                        tab("demo-tab-apartment-string", "https://www.stringfurniture.com/en-us/products/pocket", "String Pocket | String"),
                        tab("demo-tab-apartment-sideboards", "https://www.pamono.com/sideboards", "Vintage sideboards | Pamono"),
                    ),
                ),
            ),
        ),
        tabs = listOf(
            ZenSpaces.ZenItem.Tab(tab("demo-normal-hem", "https://hem.com", "Sofas | Hem")),
            ZenSpaces.ZenItem.Tab(tab("demo-normal-therapy", "https://www.apartmenttherapy.com", "Apartment Therapy")),
            ZenSpaces.ZenItem.Tab(tab("demo-normal-designboom", "https://www.designboom.com/design/", "Design | designboom")),
            ZenSpaces.ZenItem.Tab(tab("demo-normal-bloomscape", "https://bloomscape.com/plants/", "Houseplants | Bloomscape")),
            ZenSpaces.ZenItem.Tab(tab("demo-normal-hn", "https://news.ycombinator.com", "Hacker News")),
        ),
    )

    private val reading = ZenSpaces.ZenSpace(
        id = "demo-space-reading",
        name = "Reading",
        icon = "book",
        containerGuid = "demo-container-reading",
        theme = ZenSpaces.ZenSpaceTheme.fromGradientColors(listOf("#2C3E50", "#8E9AAF"), opacity = 0.82),
        pinned = listOf(
            ZenSpaces.ZenItem.Tab(tab("demo-tab-blog", "https://blog.mozilla.org", "Mozilla Blog")),
            ZenSpaces.ZenItem.Folder(
                ZenSpaces.ZenFolder(
                    id = "demo-folder-articles",
                    name = "Articles",
                    icon = "bookmark",
                    tabs = listOf(
                        tab("demo-tab-wiki-web", "https://en.wikipedia.org/wiki/World_Wide_Web", "World Wide Web"),
                        tab("demo-tab-common-mark", "https://commonmark.org", "CommonMark"),
                    ),
                    subfolders = listOf(
                        ZenSpaces.ZenFolder(
                            id = "demo-folder-specs",
                            name = "Specs",
                            icon = "page",
                            tabs = listOf(
                                tab("demo-tab-html-spec", "https://html.spec.whatwg.org", "HTML Living Standard"),
                            ),
                        ),
                    ),
                ),
            ),
        ),
    )

    private val workEssentials = listOf(
        tab("demo-ess-mail", "https://www.mozilla.org/en-US/firefox/", "Firefox"),
        tab("demo-ess-cal", "https://www.wikipedia.org", "Wikipedia"),
    )

    private val personalEssentials = listOf(
        tab("demo-ess-personal-youtube", "https://www.youtube.com", "YouTube"),
        tab("demo-ess-personal-pinterest", "https://www.pinterest.com", "Pinterest"),
        tab("demo-ess-personal-instagram", "https://www.instagram.com", "Instagram"),
        tab("demo-ess-personal-spotify", "https://open.spotify.com", "Spotify"),
        tab("demo-ess-personal-maps", "https://maps.google.com", "Google Maps"),
        tab("demo-ess-personal-nytimes", "https://www.nytimes.com", "The New York Times"),
    )

    private val readingEssentials = listOf(
        tab("demo-ess-reading-mdn", "https://developer.mozilla.org", "MDN"),
        tab("demo-ess-reading-github", "https://github.com", "GitHub"),
    )

    private val history: List<SyncedActivityService.HistoryEntry>
        get() = listOf(
            SyncedActivityService.HistoryEntry(
                title = "Mozilla",
                url = "https://www.mozilla.org",
                lastVisit = Date(System.currentTimeMillis() - 2 * 3_600_000L),
            ),
            SyncedActivityService.HistoryEntry(
                title = "Firefox on Wikipedia",
                url = "https://en.wikipedia.org/wiki/Firefox",
                lastVisit = Date(System.currentTimeMillis() - 5 * 3_600_000L),
            ),
            SyncedActivityService.HistoryEntry(
                title = "Apple",
                url = "https://www.apple.com",
                lastVisit = Date(System.currentTimeMillis() - 26 * 3_600_000L),
            ),
        )

    private fun tab(id: String, url: String, title: String) =
        ZenSpaces.ZenTab(id = id, url = url, title = title)
}

/**
 * The Zen bookmark source in demo mode: the same toolbar/mobile content the
 * iOS catalog shows, mutated in memory only (nothing is written to disk or
 * Firefox Sync), exactly like the demo spaces.
 */
class DemoBookmarks {
    /**
     * One lock for reads and read-modify-writes: the mini-browser and the share
     * activity call this singleton from separate IO workers, and two adds that
     * read the same `roots` would otherwise lose one of them.
     */
    private val lock = Any()

    private var roots: List<BookmarkNode> = initial()

    fun tree(): List<BookmarkNode> = synchronized(lock) { roots }

    /** The saved bookmark for [url], if any (see [BookmarkUrl.same]). */
    fun bookmark(url: String): BookmarkNode? = synchronized(lock) {
        flatten(roots).firstOrNull { it.kind == BookmarkNodeKind.BOOKMARK && BookmarkUrl.same(it.url, url) }
    }

    /**
     * New bookmarks land at the end of [parentId] (null or `mobile`: the
     * mobile root), like a real add. A folder that is not there refuses.
     */
    fun add(url: String, title: String, parentId: String? = null): BookmarkSaveResult = synchronized(lock) {
        val key = url.trim()
        val existing = flatten(roots).firstOrNull {
            it.kind == BookmarkNodeKind.BOOKMARK && BookmarkUrl.same(it.url, key)
        }
        if (existing != null) return@synchronized BookmarkSaveResult.ALREADY_SAVED
        val target = parentId?.takeIf { it.isNotEmpty() } ?: MOBILE_ROOT_ID
        if (target != MOBILE_ROOT_ID &&
            flatten(roots).none { it.id == target && it.kind == BookmarkNodeKind.FOLDER }
        ) {
            throw SyncError.TargetMissing
        }
        val node = BookmarkNode(
            id = UUID.randomUUID().toString(),
            kind = BookmarkNodeKind.BOOKMARK,
            title = title.trim().ifEmpty { bookmarkHost(key) },
            url = key,
        )
        if (target == MOBILE_ROOT_ID && roots.none { it.id == MOBILE_ROOT_ID }) {
            roots = roots + BookmarkNode(
                id = MOBILE_ROOT_ID,
                kind = BookmarkNodeKind.FOLDER,
                title = "Mobile Bookmarks",
                isRoot = true,
            )
        }
        roots = insert(roots, node, target, index = null)
        BookmarkSaveResult.SAVED
    }

    /**
     * Moves [id] into the folder [parentId] at [index] (null: the end), the
     * same rules as a real move: roots never move, and a folder never goes
     * into itself or below itself.
     */
    fun move(id: String, parentId: String, index: Int? = null): Boolean = synchronized(lock) {
        val all = flatten(roots)
        val target = all.firstOrNull { it.id == id } ?: return@synchronized false
        if (target.isRoot) return@synchronized false
        val destination = all.firstOrNull { it.id == parentId && it.kind == BookmarkNodeKind.FOLDER }
            ?: return@synchronized false
        if (destination.id == id || flatten(target.children).any { it.id == parentId }) return@synchronized false
        fun remove(nodes: List<BookmarkNode>): List<BookmarkNode> =
            nodes.filterNot { it.id == id }.map { it.copy(children = remove(it.children)) }
        roots = insert(remove(roots), target, parentId, index)
        true
    }

    private fun insert(
        nodes: List<BookmarkNode>,
        node: BookmarkNode,
        parentId: String,
        index: Int?,
    ): List<BookmarkNode> = nodes.map { candidate ->
        if (candidate.id == parentId) {
            val children = candidate.children.toMutableList()
            val position = (index ?: children.size).coerceIn(0, children.size)
            children.add(position, node)
            candidate.copy(children = children)
        } else {
            candidate.copy(children = insert(candidate.children, node, parentId, index))
        }
    }

    fun rename(id: String, title: String): Boolean = synchronized(lock) {
        var found = false
        fun walk(nodes: List<BookmarkNode>): List<BookmarkNode> = nodes.map { node ->
            if (node.id == id) {
                found = true
                node.copy(title = title.trim())
            } else {
                node.copy(children = walk(node.children))
            }
        }
        roots = walk(roots)
        found
    }

    /** Folders take their subtree with them; roots and folders are refused here. */
    fun delete(id: String): Boolean = synchronized(lock) {
        val target = flatten(roots).firstOrNull { it.id == id } ?: return@synchronized false
        if (target.kind == BookmarkNodeKind.FOLDER) return@synchronized false
        fun walk(nodes: List<BookmarkNode>): List<BookmarkNode> =
            nodes.filterNot { it.id == id }.map { it.copy(children = walk(it.children)) }
        roots = walk(roots)
        true
    }

    private fun flatten(nodes: List<BookmarkNode>): List<BookmarkNode> =
        nodes + nodes.flatMap { flatten(it.children) }

    private fun initial(): List<BookmarkNode> = listOf(
        BookmarkNode(
            id = TOOLBAR_ROOT_ID,
            kind = BookmarkNodeKind.FOLDER,
            title = "Bookmarks Toolbar",
            isRoot = true,
            children = listOf(
                bookmark("demo-bm-zen", "Zen Browser", "https://zen-browser.app"),
                bookmark("demo-bm-mozilla", "Mozilla", "https://www.mozilla.org"),
                bookmark("demo-bm-mdn", "MDN", "https://developer.mozilla.org"),
                BookmarkNode(
                    id = "demo-folder-reading",
                    kind = BookmarkNodeKind.FOLDER,
                    title = "Reading",
                    children = listOf(
                        bookmark("demo-bm-hn", "Hacker News", "https://news.ycombinator.com"),
                    ),
                ),
            ),
        ),
        BookmarkNode(
            id = MOBILE_ROOT_ID,
            kind = BookmarkNodeKind.FOLDER,
            title = "Mobile Bookmarks",
            isRoot = true,
            children = listOf(
                bookmark("demo-bm-wikipedia", "Wikipedia", "https://www.wikipedia.org"),
                bookmark("demo-bm-weather", "Weather", "https://www.weather.gov"),
            ),
        ),
    )

    private fun bookmark(id: String, title: String, url: String) = BookmarkNode(
        id = id,
        kind = BookmarkNodeKind.BOOKMARK,
        title = title,
        url = url,
    )

    private companion object {
        const val TOOLBAR_ROOT_ID = "toolbar"
        const val MOBILE_ROOT_ID = "mobile"
    }
}

