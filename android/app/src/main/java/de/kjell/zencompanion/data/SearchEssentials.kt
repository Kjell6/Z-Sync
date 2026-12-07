package de.kjell.zencompanion.data

import android.content.Context
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.screens.typedUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Where the essentials in the search layer come from. */
enum class SearchEssentialsSource(val storageValue: String) {
    /** A set picked in this app, kept on the phone. */
    CUSTOM("custom"),

    /** The essentials synced from Zen. */
    ZEN("zen"),
    ;

    companion object {
        fun fromStorage(value: String?): SearchEssentialsSource? =
            entries.firstOrNull { it.storageValue == value }
    }
}

/** One essential picked in this app. Zen never sees it. */
data class CustomEssential(
    val id: String = UUID.randomUUID().toString(),
    val url: String,
    val title: String,
) {
    /** The page's name, or its host when the page had none. */
    val displayTitle: String
        get() = title.trim().ifEmpty { SearchEssentialsStore.hostOf(url).ifEmpty { url } }
}

/**
 * One tile of the essentials row, whatever its source. A Zen essential keeps
 * its tab so the tile can draw Zen's own icon.
 */
data class SearchEssential(
    val id: String,
    val url: String,
    val title: String,
    /** The synced tab behind the tile; null for a custom essential. */
    val tab: ZenSpaces.ZenTab?,
) {
    val isCustom: Boolean get() = tab == null

    /** The first letter of the name (or the host), for a tile with no icon. */
    val initial: String
        get() {
            val host = SearchEssentialsStore.hostOf(url).removePrefix("www.")
            // A name that is only the address starts at the site, not at "www.".
            val source = title.trim().removePrefix("www.").ifEmpty { host }
            return source.firstOrNull()?.uppercase() ?: "?"
        }

    /** The custom essential's own id, for removing it. */
    val customId: String? get() = if (isCustom) id.removePrefix(CUSTOM_PREFIX) else null

    companion object {
        private const val CUSTOM_PREFIX = "custom:"

        fun of(custom: CustomEssential) =
            SearchEssential("$CUSTOM_PREFIX${custom.id}", custom.url, custom.displayTitle, null)

        fun of(tab: ZenSpaces.ZenTab) = SearchEssential("zen:${tab.id}", tab.url, tab.displayTitle, tab)
    }
}

/**
 * A container Zen keeps its own essentials for. Zen does not sync container
 * names, so a container is named after the spaces that use it.
 */
data class ZenEssentialsContainer(
    /** The bucket key: "default", or the container's guid. */
    val key: String,
    /** Null for the default container, which the caller names. */
    val spaceNames: String?,
) {
    companion object {
        const val DEFAULT_KEY = "default"
    }
}

/** What the store holds; read it through [SearchEssentialsStore]'s functions. */
data class SearchEssentialsState(
    /** The row shows in the search layer. On by default. */
    val enabled: Boolean = true,
    /** The source the user picked; null until they pick one. */
    val storedSource: SearchEssentialsSource? = null,
    /** The Zen container whose essentials show in per-container mode. */
    val zenContainer: String = ZenEssentialsContainer.DEFAULT_KEY,
    /** The essentials picked in this app, in row order. */
    val custom: List<CustomEssential> = emptyList(),
) {
    /**
     * The source in effect. Signed out, Zen has nothing to sync, so the
     * custom set shows; a stored Zen choice comes back with the account.
     * Without a choice, a signed-in phone starts from Zen's essentials.
     */
    fun source(signedIn: Boolean): SearchEssentialsSource =
        if (!signedIn) SearchEssentialsSource.CUSTOM else storedSource ?: SearchEssentialsSource.ZEN

    /** A page can be added from the page menu: the row is on and shows the custom set. */
    fun acceptsAdditions(signedIn: Boolean): Boolean =
        enabled && source(signedIn) == SearchEssentialsSource.CUSTOM

    /** The tiles the search layer shows. Empty when the row is off. */
    fun tiles(snapshot: ZenSpaces.ZenSnapshot, signedIn: Boolean): List<SearchEssential> =
        if (!enabled) emptyList() else previewTiles(source(signedIn), snapshot)

    /** The tiles one source would show, whether or not the row is on. */
    fun previewTiles(source: SearchEssentialsSource, snapshot: ZenSpaces.ZenSnapshot): List<SearchEssential> =
        when (source) {
            SearchEssentialsSource.CUSTOM -> custom.map(SearchEssential::of)
            SearchEssentialsSource.ZEN -> zenTabs(snapshot).filter { it.url.isNotEmpty() }.map(SearchEssential::of)
        }

    /** Zen's essentials for the chosen container, or the one shared set. */
    fun zenTabs(snapshot: ZenSpaces.ZenSnapshot): List<ZenSpaces.ZenTab> {
        // A space without a container stands in where none fits, as on iOS:
        // shared, that is every bucket; per container, the default bucket and
        // the ones no space uses.
        val first = snapshot.spaces.firstOrNull() ?: return snapshot.essentialsFor(FallbackSpace)
        if (!snapshot.isContainerSpecific) return snapshot.essentialsFor(first)
        val key = resolvedContainer(snapshot)
        val space = if (key == ZenEssentialsContainer.DEFAULT_KEY) {
            snapshot.spaces.firstOrNull { it.containerGuid.isNullOrEmpty() } ?: FallbackSpace
        } else {
            snapshot.spaces.firstOrNull { it.containerGuid == key }
        }
        return space?.let(snapshot::essentialsFor) ?: snapshot.essentials[key].orEmpty()
    }

    /** The stored container, or the default one once it is gone from Zen. */
    fun resolvedContainer(snapshot: ZenSpaces.ZenSnapshot): String =
        zenContainer.takeIf { key -> SearchEssentialsStore.containers(snapshot).any { it.key == key } }
            ?: ZenEssentialsContainer.DEFAULT_KEY

    fun containsCustom(url: String?): Boolean {
        if (url.isNullOrEmpty()) return false
        val key = SearchEssentialsStore.matchKey(url)
        return custom.any { SearchEssentialsStore.matchKey(it.url) == key }
    }

    val isFull: Boolean get() = custom.size >= SearchEssentialsStore.CUSTOM_LIMIT
}

/** A space in no container, for the essentials where no real space fits. */
private val FallbackSpace = ZenSpaces.ZenSpace(
    id = ZenEssentialsContainer.DEFAULT_KEY,
    name = "",
    icon = null,
    containerGuid = null,
    theme = null,
    pinned = emptyList(),
)

/**
 * The essentials row in the search layer: whether it shows, where its tiles
 * come from, and the set picked in this app. One instance for the app, so the
 * settings page and the browser always agree.
 */
object SearchEssentialsStore {
    /** The most custom essentials the row holds: four full rows. */
    const val CUSTOM_LIMIT = 20

    private const val KEY_ENABLED = "search_essentials_enabled"
    private const val KEY_SOURCE = "search_essentials_source"
    private const val KEY_CONTAINER = "search_essentials_container"
    private const val KEY_CUSTOM = "search_essentials_custom"

    private val _state = MutableStateFlow(SearchEssentialsState())
    val state: StateFlow<SearchEssentialsState> = _state.asStateFlow()
    @Volatile private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(BrowserSettings.PREFS_NAME, Context.MODE_PRIVATE)

    /** Reads the stored state once per process. */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val prefs = prefs(context)
        _state.value = SearchEssentialsState(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            storedSource = SearchEssentialsSource.fromStorage(prefs.getString(KEY_SOURCE, null)),
            zenContainer = prefs.getString(KEY_CONTAINER, null) ?: ZenEssentialsContainer.DEFAULT_KEY,
            custom = decode(prefs.getString(KEY_CUSTOM, null)),
        )
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        load(context)
        _state.update { it.copy(enabled = enabled) }
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun setSource(context: Context, source: SearchEssentialsSource) {
        load(context)
        _state.update { it.copy(storedSource = source) }
        prefs(context).edit().putString(KEY_SOURCE, source.storageValue).apply()
    }

    fun setContainer(context: Context, key: String) {
        load(context)
        _state.update { it.copy(zenContainer = key) }
        prefs(context).edit().putString(KEY_CONTAINER, key).apply()
    }

    /**
     * Adds the page at the end of the row. A page already in it, a full row
     * or something that is not a web address is refused.
     */
    fun addCustom(context: Context, url: String, title: String): Boolean {
        load(context)
        val scheme = url.substringBefore("://", "").lowercase()
        val current = _state.value
        if ((scheme != "http" && scheme != "https") || current.isFull || current.containsCustom(url)) return false
        updateCustom(context) { it + CustomEssential(url = url, title = title) }
        return true
    }

    /** Adds what was typed on the settings page: an address, with or without its scheme. */
    fun addCustomTyped(context: Context, text: String, title: String): Boolean {
        val url = typedUrl(text.trim()) ?: return false
        return addCustom(context, url, title)
    }

    /**
     * Whether what was typed is an address that is already one of the custom
     * essentials: it is refused for that reason, not because it is no address.
     */
    fun containsCustomTyped(text: String): Boolean =
        typedUrl(text.trim())?.let { state.value.containsCustom(it) } ?: false

    fun removeCustom(context: Context, id: String) =
        updateCustom(context) { list -> list.filterNot { it.id == id } }

    fun removeCustomUrl(context: Context, url: String) {
        val key = matchKey(url)
        updateCustom(context) { list -> list.filterNot { matchKey(it.url) == key } }
    }

    fun renameCustom(context: Context, id: String, title: String) =
        updateCustom(context) { list -> list.map { if (it.id == id) it.copy(title = title.trim()) else it } }

    /** Moves an essential one place towards the start (-1) or the end (+1). */
    fun moveCustom(context: Context, id: String, offset: Int) = updateCustom(context) { list ->
        val index = list.indexOfFirst { it.id == id }
        val target = index + offset
        if (index < 0 || target !in list.indices) {
            list
        } else {
            list.toMutableList().apply { add(target, removeAt(index)) }
        }
    }

    private fun updateCustom(context: Context, change: (List<CustomEssential>) -> List<CustomEssential>) {
        load(context)
        _state.update { it.copy(custom = change(it.custom)) }
        prefs(context).edit().putString(KEY_CUSTOM, encode(_state.value.custom)).apply()
    }

    /**
     * The containers to pick from: the default one first, then each container
     * a space uses, in space order. Empty when Zen shares one set.
     */
    fun containers(snapshot: ZenSpaces.ZenSnapshot): List<ZenEssentialsContainer> {
        if (!snapshot.isContainerSpecific) return emptyList()
        val names = linkedMapOf<String, MutableList<String>>()
        for (space in snapshot.spaces) {
            val guid = space.containerGuid?.takeIf { it.isNotEmpty() } ?: continue
            names.getOrPut(guid) { mutableListOf() }.add(space.name)
        }
        return listOf(ZenEssentialsContainer(ZenEssentialsContainer.DEFAULT_KEY, null)) +
            names.map { (guid, spaces) -> ZenEssentialsContainer(guid, spaces.joinToString(", ")) }
    }

    /**
     * How many tiles share a row: at most five, and rows as even as they can
     * be. Five fit on one row, six are 3+3, seven 4+3, eight 4+4, nine 5+4,
     * ten 5+5, eleven 4+4+3. Same rule as iOS.
     */
    fun columnCount(count: Int): Int {
        if (count <= 0) return 1
        val rows = (count + 4) / 5
        return (count + rows - 1) / rows
    }

    /**
     * Two addresses are the same essential when they differ only in the
     * scheme, a leading "www.", a trailing slash or the fragment.
     */
    fun matchKey(raw: String): String {
        // By hand rather than through java.net.URI, which refuses characters
        // a WebView leaves unescaped (| { } in a query) and has no host for
        // names with an underscore.
        val rest = raw.substringAfter("://", raw).substringBefore('#')
        val authorityEnd = rest.indexOfAny(charArrayOf('/', '?')).let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd).substringAfterLast('@').lowercase().removePrefix("www.")
        return (authority + rest.substring(authorityEnd)).trimEnd('/').lowercase()
    }

    /** The address's host, or "" when it has none. */
    fun hostOf(url: String): String =
        url.substringAfter("://", "")
            .substringBefore('#')
            .let { rest -> rest.substring(0, rest.indexOfAny(charArrayOf('/', '?')).let { if (it < 0) rest.length else it }) }
            .substringAfterLast('@')
            .substringBefore(':')
            .lowercase()

    private fun encode(list: List<CustomEssential>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("url", it.url).put("title", it.title)) }
    }.toString()

    private fun decode(raw: String?): List<CustomEssential> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val url = item.optString("url").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                CustomEssential(
                    id = item.optString("id").ifEmpty { UUID.randomUUID().toString() },
                    url = url,
                    title = item.optString("title"),
                )
            }
        }.getOrDefault(emptyList())
    }
}
