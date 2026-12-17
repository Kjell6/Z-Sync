package de.kjell.zencompanion.data

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.util.Log
import de.kjell.zencompanion.util.moveOver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** What the quick browser can block. Each has its own switch. */
enum class BlockCategory(internal val storageKey: String) {
    ADS("ads"),
    TRACKERS("trackers"),
    COOKIE_BANNERS("cookie_banners"),
}

/** What the app does with a cookie banner it finds by itself. */
enum class CookieBannerMode(internal val storageValue: String) {
    /** Answer "Reject all", as the switch did before the choice existed. */
    DECLINE("decline"),

    /** Answer "Accept all". */
    ACCEPT("accept"),

    /** Leave the banner to the reader. */
    OFF("off"),
    ;

    internal companion object {
        /**
         * The stored three-way choice. The switch it replaced saved a Boolean:
         * on was "decline", its only action. A stored mode wins.
         */
        fun fromStorage(stored: String?, legacySwitch: Boolean?): CookieBannerMode =
            entries.firstOrNull { it.storageValue == stored }
                ?: if (legacySwitch == false) OFF else DECLINE
    }
}

/** The key a site's own switches are stored under: the host without `www.`. */
fun blockingSiteKey(host: String): String = host.lowercase().trimEnd('.').removePrefix("www.")

/**
 * The three switches in Settings, and the sites where one of them is turned
 * off from the browser menu. A site can only turn off what Settings has on.
 */
data class ContentBlockingSettings(
    val ads: Boolean = true,
    val trackers: Boolean = true,
    val cookieBannerMode: CookieBannerMode = CookieBannerMode.DECLINE,
    /**
     * Hides the page elements EasyList names, not just the requests: the empty
     * boxes ads leave behind. Follows the ads switch.
     */
    val cosmetic: Boolean = true,
    val offForSites: Map<BlockCategory, Set<String>> = emptyMap(),
    /** Ids of optional regional filter lists enabled by the user. */
    val enabledRegionalLists: Set<String> = emptySet(),
) {
    fun isOn(category: BlockCategory): Boolean = when (category) {
        BlockCategory.ADS -> ads
        BlockCategory.TRACKERS -> trackers
        BlockCategory.COOKIE_BANNERS -> cookieBannerMode != CookieBannerMode.OFF
    }

    /** On in Settings and not turned off for the site of [host]. */
    fun isOn(category: BlockCategory, host: String?): Boolean =
        isOn(category) && (host == null || blockingSiteKey(host) !in offForSites[category].orEmpty())

    /** True when [list] should be applied on [host]. */
    internal fun isListActive(list: FilterList, host: String? = null): Boolean =
        isOn(list.category, host) && (!list.isOptional || list.id in enabledRegionalLists)

    fun withRegionalList(id: String, on: Boolean): ContentBlockingSettings =
        copy(enabledRegionalLists = if (on) enabledRegionalLists + id else enabledRegionalLists - id)

    fun with(category: BlockCategory, on: Boolean): ContentBlockingSettings = when (category) {
        BlockCategory.ADS -> copy(ads = on)
        BlockCategory.TRACKERS -> copy(trackers = on)
        BlockCategory.COOKIE_BANNERS ->
            copy(cookieBannerMode = if (on) CookieBannerMode.DECLINE else CookieBannerMode.OFF)
    }

    fun withSite(category: BlockCategory, host: String, on: Boolean): ContentBlockingSettings {
        val site = blockingSiteKey(host)
        val sites = offForSites[category].orEmpty()
        val updated = if (on) sites - site else sites + site
        return copy(offForSites = offForSites + (category to updated))
    }

    /** Every switch that is on in Settings is off for this site. */
    fun allOffFor(host: String): Boolean {
        val active = BlockCategory.entries.filter { isOn(it) }
        return active.isNotEmpty() && active.none { isOn(it, host) }
    }

    /** The sites where cookie banners are left alone. */
    fun cookieBannerSitesOff(): Set<String> = offForSites[BlockCategory.COOKIE_BANNERS].orEmpty()
}

/** Reads and writes the switches and the update bookkeeping. */
internal class ContentBlockingStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): ContentBlockingSettings = ContentBlockingSettings(
        ads = prefs.getBoolean(key(BlockCategory.ADS), true),
        trackers = prefs.getBoolean(key(BlockCategory.TRACKERS), true),
        cookieBannerMode = CookieBannerMode.fromStorage(
            stored = prefs.getString(KEY_COOKIE_MODE, null),
            legacySwitch = key(BlockCategory.COOKIE_BANNERS).takeIf(prefs::contains)?.let { prefs.getBoolean(it, true) },
        ),
        cosmetic = prefs.getBoolean(KEY_COSMETIC, true),
        offForSites = BlockCategory.entries.associateWith { category ->
            prefs.getStringSet(siteKey(category), emptySet()).orEmpty().toSet()
        },
        // Nothing saved yet: the lists for the phone's languages. Once any
        // blocking setting is saved, the selection is the reader's own.
        enabledRegionalLists = prefs.getStringSet(KEY_REGIONAL, null)?.toSet()
            ?: FilterList.defaultRegionalLists(deviceLanguages()),
    )

    private fun deviceLanguages(): List<String> {
        val locales = android.content.res.Resources.getSystem().configuration.locales
        return (0 until locales.size()).map { locales[it].toLanguageTag() }
    }

    fun save(settings: ContentBlockingSettings) {
        prefs.edit().apply {
            putBoolean(KEY_COSMETIC, settings.cosmetic)
            putString(KEY_COOKIE_MODE, settings.cookieBannerMode.storageValue)
            putStringSet(KEY_REGIONAL, settings.enabledRegionalLists)
            BlockCategory.entries.forEach { category ->
                putBoolean(key(category), settings.isOn(category))
                putStringSet(siteKey(category), settings.offForSites[category].orEmpty())
            }
        }.apply()
    }

    /** What the last check of one list left behind. */
    fun listState(id: String): FilterListState = FilterListState(
        validators = FilterListValidators(
            etag = prefs.getString("${stateKey(id)}_etag", null),
            lastModified = prefs.getString("${stateKey(id)}_modified", null),
        ),
        checkedAt = prefs.getLong("${stateKey(id)}_checked_at", 0L),
    )

    fun saveListState(id: String, state: FilterListState) {
        prefs.edit()
            .putString("${stateKey(id)}_etag", state.validators.etag)
            .putString("${stateKey(id)}_modified", state.validators.lastModified)
            .putLong("${stateKey(id)}_checked_at", state.checkedAt)
            .apply()
    }

    private fun key(category: BlockCategory) = "block_${category.storageKey}"
    private fun siteKey(category: BlockCategory) = "off_for_sites_${category.storageKey}"
    private fun stateKey(id: String) = "list_state_$id"

    private companion object {
        const val PREFS = "content_blocking"
        const val KEY_COSMETIC = "cosmetic"
        const val KEY_COOKIE_MODE = "cookie_banner_mode"
        const val KEY_REGIONAL = "regional_lists"
    }
}

/**
 * One filter list, as shipped in the app and as downloaded. The table is a
 * plain list, so adding a list is one line.
 */
internal class FilterList(
    /** Stable key for the downloaded file and the saved validators. */
    val id: String,
    val url: String,
    /** The copy in the assets, under content-blocking/; null for a list that
     * only ever comes from the network, and is used once it arrived. */
    val assetName: String?,
    val category: BlockCategory,
    /** Non-null for optional regional lists shown in Settings; null for core lists. */
    val title: String? = null,
    /** The language a regional list is for (`de`, `fr`, …). The list is on by
     * default when the phone has this language among its preferred ones. */
    val language: String? = null,
    /** Minimum parsed network rules required to accept a downloaded copy. */
    val minRules: Int = FilterListUpdates.MIN_RULES,
) {
    /** The download in files/content-blocking/. */
    val fileName: String get() = "$id.txt"

    /** True for a list that has no copy in the app. */
    val isRuntimeOnly: Boolean get() = assetName == null

    /** True for a user-opt-in regional list. */
    val isOptional: Boolean get() = title != null

    companion object {
        val EASYLIST = FilterList(
            id = "easylist",
            url = "https://easylist.to/easylist/easylist.txt",
            assetName = "easylist.txt",
            category = BlockCategory.ADS,
        )
        val EASYPRIVACY = FilterList(
            id = "easyprivacy",
            url = "https://easylist.to/easylist/easyprivacy.txt",
            assetName = "easyprivacy.txt",
            category = BlockCategory.TRACKERS,
        )

        /** Runtime-only lists are fetched from upstream and never shipped. */
        val PETER_LOWE = FilterList(
            id = "peterlowe",
            url = "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&mimetype=plaintext",
            assetName = null,
            category = BlockCategory.ADS,
        )
        val HAGEZI_LIGHT = FilterList(
            id = "hagezi-light",
            url = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt",
            assetName = null,
            category = BlockCategory.ADS,
        )
        val ADGUARD_MOBILE = FilterList(
            id = "adguard-mobile",
            url = "https://filters.adtidy.org/extension/chromium/filters/11.txt",
            assetName = null,
            category = BlockCategory.ADS,
            minRules = 100,
        )
        val UBLOCK_FILTERS = FilterList(
            id = "ublock-filters",
            url = "https://ublockorigin.github.io/uAssets/filters/filters.txt",
            assetName = null,
            category = BlockCategory.ADS,
            minRules = 100,
        )
        val RU_ADLIST = FilterList(
            id = "ruadlist",
            url = "https://raw.githubusercontent.com/dimisa-RUAdList/RUAdListCDN/main/lists/ruadlist.ubo.min.txt",
            assetName = null,
            category = BlockCategory.ADS,
            title = "Russian",
            language = "ru",
            minRules = 100,
        )
        val EASYLIST_DE = FilterList(
            id = "easylist-de",
            url = "https://easylist.to/easylistgermany/easylistgermany.txt",
            assetName = null,
            category = BlockCategory.ADS,
            title = "German",
            language = "de",
            minRules = 100,
        )
        val LISTE_FR = FilterList(
            id = "easylist-fr",
            url = "https://easylist-downloads.adblockplus.org/liste_fr.txt",
            assetName = null,
            category = BlockCategory.ADS,
            title = "French",
            language = "fr",
            minRules = 100,
        )
        val EASYLIST_ES = FilterList(
            id = "easylist-es",
            url = "https://easylist-downloads.adblockplus.org/easylistspanish.txt",
            assetName = null,
            category = BlockCategory.ADS,
            title = "Spanish",
            language = "es",
            minRules = 100,
        )
        val EASYLIST_CN = FilterList(
            id = "easylist-cn",
            url = "https://easylist-downloads.adblockplus.org/easylistchina.txt",
            assetName = null,
            category = BlockCategory.ADS,
            title = "Chinese",
            language = "zh",
            minRules = 100,
        )
        val regional = listOf(EASYLIST_DE, LISTE_FR, EASYLIST_ES, EASYLIST_CN, RU_ADLIST)

        /** The regional lists that are on before the reader chose any: those
         * for the languages the phone prefers, as uBlock Origin, Brave and
         * AdGuard do. */
        fun defaultRegionalLists(preferredLanguages: List<String>): Set<String> {
            val codes = preferredLanguages.map { it.split('-', '_').first().lowercase() }.toSet()
            return regional.filter { it.language in codes }.map { it.id }.toSet()
        }
        val all = listOf(EASYLIST, EASYPRIVACY, PETER_LOWE, HAGEZI_LIGHT, ADGUARD_MOBILE, UBLOCK_FILTERS) + regional
        val byId: Map<String, FilterList> = all.associateBy { it.id }
    }
}

/** What one list's last download left behind, to ask "only if changed". */
internal data class FilterListValidators(
    val etag: String? = null,
    val lastModified: String? = null,
) {
    val isEmpty: Boolean get() = etag == null && lastModified == null

    /** `If-None-Match` / `If-Modified-Since`, only for what was stored. */
    val requestHeaders: Map<String, String>
        get() = buildMap {
            etag?.let { put("If-None-Match", it) }
            lastModified?.let { put("If-Modified-Since", it) }
        }

    companion object {
        val NONE = FilterListValidators()
    }
}

/**
 * What the last check of one list left behind. [checkedAt] is when a server
 * last answered for this list (a full copy or a 304); a failed download
 * leaves it alone, so the next launch tries that list again.
 */
internal data class FilterListState(
    val validators: FilterListValidators = FilterListValidators.NONE,
    val checkedAt: Long = 0L,
)

/** The answer to one list's conditional request. */
internal sealed interface FilterListDownload {
    /** 304: the file we have is current. Keep it. */
    data object NotModified : FilterListDownload

    /** A full copy arrived, with its new validators. */
    data class Downloaded(val text: String, val validators: FilterListValidators) : FilterListDownload

    /** Anything else: keep the file, try again later. */
    data object Failed : FilterListDownload
}

/** When to download fresh lists, and which downloads to trust. */
internal object FilterListUpdates {
    /** Checked once a day. A list that hasn't changed costs one 304, no body. */
    const val INTERVAL_MS = 24L * 60 * 60 * 1000
    /** Well above the real lists, so a broken server can't fill the phone. */
    const val MAX_BYTES = 16 * 1024 * 1024

    /** The smallest real list (Peter Lowe's) has about 3,500 rules, the biggest
     * tens of thousands; far fewer means a bad download. */
    const val MIN_RULES = 1_000

    /** A clock set back (or a value from the future) counts as due. */
    fun isDue(lastCheck: Long, now: Long): Boolean = lastCheck <= 0 || now - lastCheck >= INTERVAL_MS || lastCheck > now

    /**
     * What one answer means for the list: a 304 keeps the file, a 200 brings
     * a new text, and anything else (or a 200 without a body) is retried next
     * time. Each list is decided alone.
     */
    fun outcome(status: Int, text: String?, etag: String?, lastModified: String?): FilterListDownload = when {
        status == 304 -> FilterListDownload.NotModified
        status == 200 && text != null -> FilterListDownload.Downloaded(text, FilterListValidators(etag, lastModified))
        else -> FilterListDownload.Failed
    }

    /** The parsed list, or null when the download isn't a usable filter list. */
    fun accept(text: String, minRules: Int = MIN_RULES): BlockList? {
        val trimmed = text.trimStart()
        if (!trimmed.startsWith("[Adblock") && !trimmed.startsWith("[uBlock") && !trimmed.startsWith("!")) return null
        return BlockList.parse(text).takeIf { it.ruleCount >= minRules }
    }

    /**
     * The copy to use when both parse: the downloaded one only when it is at
     * least as new as the bundled one, so a newer list that came with an app
     * update isn't held back by an older download. Versions are fixed-width
     * timestamps (`202610242150`), so plain string order is newness; a version
     * missing on either side keeps the download, as before.
     */
    fun chooseList(bundled: BlockList?, downloaded: BlockList?): BlockList? {
        if (downloaded == null) return bundled
        if (bundled == null) return downloaded
        return if (prefersDownload(bundled.version, downloaded.version)) downloaded else bundled
    }

    /** [chooseList]'s rule on the two versions alone, so the loser needn't be parsed. */
    fun prefersDownload(bundledVersion: String?, downloadedVersion: String?): Boolean =
        bundledVersion == null || downloadedVersion == null || downloadedVersion >= bundledVersion
}

/**
 * The app's content blocker: the switches, and the two lists once they are
 * loaded. Lists load in the background at app start; they update daily, and
 * the lists in use stay in place until a new copy is ready.
 */
object ContentBlocking {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    private var store: ContentBlockingStore? = null
    private val updateMutex = Mutex()
    private var observingForeground = false

    private val _settings = MutableStateFlow(ContentBlockingSettings())
    val settings: StateFlow<ContentBlockingSettings> = _settings.asStateFlow()

    /**
     * One parsed list per filter list id: a category can hold several lists.
     * The match cache belongs to the snapshot, so publishing new lists and
     * dropping stale matches are one atomic swap.
     */
    @Volatile
    private var published = ListSnapshot(emptyMap())

    /**
     * The ad list's element rules, parsed off the main thread whenever the
     * lists load, with the generic chunks ready to hand to a page.
     */
    @Volatile
    private var cosmeticRules: CosmeticPayload? = null

    /**
     * Open until the lists read at launch are in memory. A page restored at
     * launch asks before they are: its requests wait for them, briefly,
     * instead of all going through unblocked.
     */
    private val launchLoad = CountDownLatch(1)

    /** Counts started loads: only the newest one publishes its results. */
    private val loadGeneration = AtomicInteger()

    /**
     * Guards the generation check and the publication of a load's results:
     * a newer load that starts between the two must not have its fields
     * overwritten by the older one's.
     */
    private val publishLock = Any()

    @Volatile
    private var consentScript: String? = null

    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        val store = ContentBlockingStore(app).also { store = it }
        _settings.value = store.load()
        scope.launch {
            var superseded = false
            try {
                superseded = !loadLists(app)
            } finally {
                // A load that fails never publishes: pages keep their wait
                // short instead of hanging on the full timeout. A load a newer
                // one replaced leaves the release to that one, which counts
                // down when it publishes.
                if (!superseded) launchLoad.countDown()
            }
            updateIfDue(app, store)
        }
        observeForeground(app)
    }

    fun update(settings: ContentBlockingSettings) {
        val previousRegional = _settings.value.enabledRegionalLists
        val regionalChanged = previousRegional != settings.enabledRegionalLists
        synchronized(publishLock) {
            // A load already running read the old selection: it must not publish.
            if (regionalChanged) loadGeneration.incrementAndGet()
            // A list turned off takes its element rules and scriptlets along
            // at once: until the lists are read again, pages hear "loading".
            if (!settings.enabledRegionalLists.containsAll(previousRegional)) cosmeticRules = null
            // Under the same lock as a load's start, so no load can pair the
            // new generation with the old selection.
            _settings.value = settings
        }
        store?.save(settings)
        if (regionalChanged) {
            val app = appContext
            val currentStore = store
            if (app != null && currentStore != null) {
                scope.launch {
                    loadLists(app)
                    updateIfDue(app, currentStore)
                }
            }
        }
    }

    /** The category that blocks [requestHost] on a page from [pageHost], if any. */
    fun blockedCategory(
        requestHost: String,
        pageHost: String?,
        settings: ContentBlockingSettings,
        resourceType: BlockResourceType? = null,
        requestUrl: String? = null,
    ): BlockCategory? {
        // Asked on a WebView network thread, never the main one.
        if (launchLoad.count > 0 && (settings.ads || settings.trackers)) {
            launchLoad.await(LAUNCH_LOAD_WAIT_SECONDS, TimeUnit.SECONDS)
        }
        val matching = published.matching(requestHost, pageHost, resourceType, requestUrl)
        for (id in matching) {
            val filter = FilterList.byId[id] ?: continue
            if (settings.isListActive(filter, pageHost)) return filter.category
        }
        return null
    }

    /**
     * The element rules for a document as the cosmetic script reads them: a
     * JSON array of CSS chunks, or "[]" when nothing applies. [frameHost] picks
     * the site's own selectors; [pageHost] is the top page that the ads switch
     * and its own off switch are decided on.
     */
    fun cosmeticCSS(frameHost: String?, pageHost: String?, settings: ContentBlockingSettings): String =
        cosmeticCSS(cosmeticRules, frameHost, pageHost, settings)

    /** JSON payload of procedural rules and scriptlets for [frameHost], or empty string. */
    fun cosmeticRuntime(frameHost: String?, pageHost: String?, settings: ContentBlockingSettings): String {
        if (!settings.cosmetic || !settings.isOn(BlockCategory.ADS, pageHost)) return ""
        // Still reading the lists: say so, so the script asks again once the
        // element rules arrive instead of taking "no rules" for an answer.
        val payload = cosmeticRules ?: return COSMETIC_LOADING
        val host = frameHost?.takeIf { it.isNotEmpty() } ?: pageHost ?: return ""
        return payload.filters.runtimePayloadJSON(host)
    }

    /** The bundled autoconsent script, read once. */
    fun consentScript(context: Context): String? {
        consentScript?.let { return it }
        return runCatching {
            context.assets.open("$ASSET_DIR/autoconsent.js").bufferedReader().use { it.readText() }
        }.getOrNull()?.also { consentScript = it }
    }

    /** An app left open for days still updates: checked each time it comes back. */
    private fun observeForeground(context: Context) {
        val application = context as? Application ?: return
        if (observingForeground) return
        observingForeground = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                scope.launch { store?.let { updateIfDue(application, it) } }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /**
     * Downloads what changed, at most once a day per list, and reloads the
     * lists. The lists in use stay in place until a new copy parsed and its
     * file was written.
     */
    private suspend fun updateIfDue(context: Context, store: ContentBlockingStore) {
        // One batch at a time. A call that waited reads the settings now, so
        // a regional list turned on while the last batch ran is fetched too.
        updateMutex.withLock {
            val settings = _settings.value
            // Nothing to keep current while both list switches are off.
            if (!settings.ads && !settings.trackers) return
            val now = System.currentTimeMillis()
            // Each list is decided alone: the one that failed is retried, the
            // one checked a minute ago waits for tomorrow.
            val active = FilterList.all.filter { !it.isOptional || settings.enabledRegionalLists.contains(it.id) }
            val due = active.filter { FilterListUpdates.isDue(store.listState(it.id).checkedAt, now) }
            if (due.isEmpty()) return
            if (downloadDue(context, store, due, now)) loadLists(context)
        }
    }

    /**
     * One conditional request per due list. A good download replaces that
     * list's own file only, so one list that fails doesn't touch the others.
     * The check time moves only when a server answered, so a failure is
     * retried next time.
     */
    private fun downloadDue(
        context: Context,
        store: ContentBlockingStore,
        lists: List<FilterList>,
        now: Long,
    ): Boolean {
        var changed = false
        for (list in lists) {
            // A regional list turned off while the batch runs is not asked for.
            if (list.isOptional && list.id !in _settings.value.enabledRegionalLists) continue
            val target = downloadedFile(context, list)
            val state = store.listState(list.id)
            // Validators only count while the file they describe is usable: a
            // cache that is missing or rejected is asked for in full, so a 200
            // can repair it.
            val cached = if (target.exists()) runCatching { target.readText() }.getOrNull() else null
            val usable = cached?.let { FilterListUpdates.accept(it, list.minRules) } != null
            val validators = if (usable) state.validators else FilterListValidators.NONE
            when (val result = fetch(list.url, validators)) {
                FilterListDownload.NotModified ->
                    store.saveListState(list.id, state.copy(checkedAt = now))

                is FilterListDownload.Downloaded -> {
                    if (FilterListUpdates.accept(result.text, list.minRules) == null) continue
                    if (!replaceFile(target, result.text)) continue
                    store.saveListState(list.id, FilterListState(result.validators, now))
                    changed = true
                }

                FilterListDownload.Failed -> Unit
            }
        }
        return changed
    }

    /** False when a newer load started meanwhile and this one published nothing. */
    private fun loadLists(context: Context): Boolean {
        // The generation and the selection it loads are taken together.
        val (generation, enabledRegional) = synchronized(publishLock) {
            loadGeneration.incrementAndGet() to _settings.value.enabledRegionalLists
        }
        val loaded = HashMap<String, BlockList>()
        val adTexts = ArrayList<String>()
        for (list in FilterList.all) {
            if (list.isOptional && list.id !in enabledRegional) continue
            val downloadedText = downloadedFile(context, list).takeIf { it.exists() }
                ?.let { runCatching { it.readText() }.getOrNull() }
            // Only the header of the bundled copy is read to compare versions:
            // parsing a list costs seconds on a phone, and at launch pages
            // wait for these lists.
            val bundledVersion = list.assetName?.let { asset ->
                runCatching {
                    context.assets.open("$ASSET_DIR/$asset").bufferedReader().use { BlockList.headerVersion(it) }
                }.getOrNull()
            }
            val downloaded = downloadedText
                ?.takeIf { FilterListUpdates.prefersDownload(bundledVersion, BlockList.headerVersion(it.reader())) }
                ?.let { FilterListUpdates.accept(it, list.minRules) }
            val chosenText: String
            val chosen: BlockList
            if (downloaded != null && downloadedText != null) {
                chosen = downloaded
                chosenText = downloadedText
            } else {
                chosenText = list.assetName?.let { asset ->
                    runCatching {
                        context.assets.open("$ASSET_DIR/$asset").bufferedReader().use { it.readText() }
                    }.getOrNull()
                } ?: continue
                chosen = BlockList.parse(chosenText)
            }
            loaded[list.id] = chosen
            if (list.category == BlockCategory.ADS) {
                adTexts.add(chosenText)
            }
        }
        val cosmetic = adTexts.takeIf { it.isNotEmpty() }?.let { CosmeticPayload(CosmeticFilters.parse(it)) }
        // A newer load started meanwhile: its results are the ones to keep.
        // The check and the writes share one lock, so a load that starts in
        // between can't be half-overwritten by this one.
        synchronized(publishLock) {
            if (generation != loadGeneration.get()) return false
            published = ListSnapshot(loaded)
            // The element rules are swapped only once the new ones are parsed,
            // so a failed read leaves the previous ones in use.
            cosmetic?.let { cosmeticRules = it }
            // Whatever load published, pages can stop waiting for the launch
            // one: the lists are in memory now.
            launchLoad.countDown()
        }
        return true
    }

    /** Writes next to the list and renames over the old copy, atomically. */
    private fun replaceFile(target: File, text: String): Boolean {
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, "${target.name}.part")
        val written = runCatching { partial.writeText(text) }.isSuccess
        if (written && partial.moveOver(target)) return true
        partial.delete()
        return false
    }

    /** One list's answer, decided by `outcome`: a 304 costs no body. */
    private fun fetch(address: String, validators: FilterListValidators): FilterListDownload {
        val connection = URL(address).openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 30_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            validators.requestHeaders.forEach { (field, value) -> connection.setRequestProperty(field, value) }
            val status = connection.responseCode
            val etag = connection.getHeaderField("ETag")
            val lastModified = connection.getHeaderField("Last-Modified")
            val text = if (status == HttpURLConnection.HTTP_OK) readBody(connection) else null
            FilterListUpdates.outcome(status, text, etag, lastModified)
        } catch (error: IOException) {
            Log.i(TAG, "List download failed: ${error.message}")
            FilterListDownload.Failed
        } finally {
            connection.disconnect()
        }
    }

    /** Reading stops at the size limit, so a broken server can't fill memory. */
    private fun readBody(connection: HttpURLConnection): String {
        val bytes = connection.inputStream.use { input ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                buffer.write(chunk, 0, read)
                if (buffer.size() > FilterListUpdates.MAX_BYTES) throw IOException("list too large")
            }
            buffer.toByteArray()
        }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun downloadedFile(context: Context, list: FilterList) =
        File(File(context.filesDir, ASSET_DIR), list.fileName)

    private const val ASSET_DIR = "content-blocking"

    /** Long enough for the lists to load on a slow phone, short enough that a stuck read can't hang a page. */
    private const val LAUNCH_LOAD_WAIT_SECONDS = 5L
    private const val TAG = "ContentBlocking"
}

/**
 * The category of the first list in [lists] that blocks [requestHost], for the
 * switches on in [settings]. Every list of an enabled category is checked, so
 * one category can hold several lists.
 */
internal fun blockingCategory(
    lists: Map<String, BlockList>,
    requestHost: String,
    pageHost: String?,
    settings: ContentBlockingSettings,
    resourceType: BlockResourceType? = null,
    requestUrl: String? = null,
): BlockCategory? {
    for ((id, list) in lists) {
        val filter = FilterList.byId[id] ?: continue
        if (settings.isListActive(filter, pageHost) && list.blocks(requestHost, pageHost, resourceType, requestUrl)) {
            return filter.category
        }
    }
    return null
}

/** Ids of the lists in [lists] that block [requestHost], whatever the switches say. */
internal fun matchingLists(
    lists: Map<String, BlockList>,
    requestHost: String,
    pageHost: String?,
    resourceType: BlockResourceType? = null,
    requestUrl: String? = null,
): List<String> =
    lists.filter { (_, list) -> list.blocks(requestHost, pageHost, resourceType, requestUrl) }.keys.toList()

/**
 * The lists in use together with the match cache built for that exact
 * snapshot. A page asks about the same few hosts/URLs again and again, so the
 * answer is kept. Publishing new lists swaps the whole snapshot, so a lookup
 * still holding the old one writes only into the old cache.
 */
internal class ListSnapshot(val lists: Map<String, BlockList>) {
    private val hasUrlRules = lists.values.any { it.urlRules.isNotEmpty() || it.urlExceptions.isNotEmpty() }
    private val matchCache = ConcurrentHashMap<MatchKey, List<String>>()

    private data class MatchKey(
        val target: String,
        val page: String?,
        val resourceType: BlockResourceType?,
    )

    fun matching(
        requestHost: String,
        pageHost: String?,
        resourceType: BlockResourceType? = null,
        requestUrl: String? = null,
    ): List<String> {
        val target = if (hasUrlRules && requestUrl != null) requestUrl.substringBefore('#') else requestHost
        val key = MatchKey(target, pageHost, resourceType)
        return matchCache[key] ?: matchingLists(lists, requestHost, pageHost, resourceType, requestUrl).also {
            // Bounded: a long session visits many URLs, and the common ones
            // refill at once.
            if (matchCache.size >= MATCH_CACHE_LIMIT) matchCache.clear()
            matchCache[key] = it
        }
    }
}

/** Most host pairs kept in one snapshot's match cache. */
private const val MATCH_CACHE_LIMIT = 4096

/**
 * The ad list's element rules, with the generic chunks built once. Hiding
 * follows the ads switch and the cosmetic switch, never the trackers one.
 */
internal class CosmeticPayload(val filters: CosmeticFilters) {
    private val genericChunks: List<String> = CosmeticFilters.cssChunks(filters.generic)

    /**
     * The chunks for [host]: the generic rules, minus the ones the site
     * excepts, then the rules listed for the site and its parent domains. The
     * common case (no exceptions) reuses the cached generic chunks.
     */
    fun chunksFor(host: String?): List<String> {
        val chunks = ArrayList<String>()
        val excluded = if (host.isNullOrEmpty()) emptySet() else filters.excludedGeneric(host)
        if (excluded.isEmpty()) {
            chunks.addAll(genericChunks)
        } else {
            chunks.addAll(CosmeticFilters.cssChunks(filters.generic.filter { it !in excluded }))
        }
        if (!host.isNullOrEmpty()) chunks.addAll(CosmeticFilters.cssChunks(filters.selectors(host)))
        return chunks
    }
}

/**
 * The CSS for one document, as the JSON array of chunks the script parses.
 * Before the lists are read at startup the answer is [COSMETIC_LOADING]; the
 * script then asks again instead of treating the page as finished.
 */
internal fun cosmeticCSS(
    rules: CosmeticPayload?,
    frameHost: String?,
    pageHost: String?,
    settings: ContentBlockingSettings,
): String {
    if (!settings.cosmetic) return "[]"
    if (!settings.isOn(BlockCategory.ADS, pageHost)) return "[]"
    val payload = rules ?: return COSMETIC_LOADING
    val host = frameHost?.takeIf { it.isNotEmpty() } ?: pageHost
    return JSONArray(payload.chunksFor(host)).toString()
}

/** The answer while the lists are still loading: not JSON, so the script retries. */
internal const val COSMETIC_LOADING = "loading"
