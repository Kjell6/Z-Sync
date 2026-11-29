package de.kjell.zencompanion.data

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** What the quick browser can block. Each has its own switch. */
enum class BlockCategory(internal val storageKey: String) {
    ADS("ads"),
    TRACKERS("trackers"),
    COOKIE_BANNERS("cookie_banners"),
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
    val cookieBanners: Boolean = true,
    /**
     * Hides the page elements EasyList names, not just the requests: the empty
     * boxes ads leave behind. Follows the ads switch.
     */
    val cosmetic: Boolean = true,
    val offForSites: Map<BlockCategory, Set<String>> = emptyMap(),
) {
    fun isOn(category: BlockCategory): Boolean = when (category) {
        BlockCategory.ADS -> ads
        BlockCategory.TRACKERS -> trackers
        BlockCategory.COOKIE_BANNERS -> cookieBanners
    }

    /** On in Settings and not turned off for the site of [host]. */
    fun isOn(category: BlockCategory, host: String?): Boolean =
        isOn(category) && (host == null || blockingSiteKey(host) !in offForSites[category].orEmpty())

    fun with(category: BlockCategory, on: Boolean): ContentBlockingSettings = when (category) {
        BlockCategory.ADS -> copy(ads = on)
        BlockCategory.TRACKERS -> copy(trackers = on)
        BlockCategory.COOKIE_BANNERS -> copy(cookieBanners = on)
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
        cookieBanners = prefs.getBoolean(key(BlockCategory.COOKIE_BANNERS), true),
        cosmetic = prefs.getBoolean(KEY_COSMETIC, true),
        offForSites = BlockCategory.entries.associateWith { category ->
            prefs.getStringSet(siteKey(category), emptySet()).orEmpty().toSet()
        },
    )

    fun save(settings: ContentBlockingSettings) {
        prefs.edit().apply {
            putBoolean(KEY_COSMETIC, settings.cosmetic)
            BlockCategory.entries.forEach { category ->
                putBoolean(key(category), settings.isOn(category))
                putStringSet(siteKey(category), settings.offForSites[category].orEmpty())
            }
        }.apply()
    }

    /** Whether the setup question was answered. */
    var asked: Boolean
        get() = prefs.getBoolean(KEY_ASKED, false)
        set(value) = prefs.edit().putBoolean(KEY_ASKED, value).apply()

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
        const val KEY_ASKED = "setup_asked"
        const val KEY_COSMETIC = "cosmetic"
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
) {
    /** The download in files/content-blocking/. */
    val fileName: String get() = "$id.txt"

    /** True for a list that has no copy in the app. */
    val isRuntimeOnly: Boolean get() = assetName == null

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

        /**
         * Peter Lowe's list and HaGeZi's light list are fetched only, never
         * shipped: their licenses don't allow a bundled copy here (see
         * `docs/content-blocking-lists.md`). Both are ad lists.
         */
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
        val all = listOf(EASYLIST, EASYPRIVACY, PETER_LOWE, HAGEZI_LIGHT)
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
    fun accept(text: String): BlockList? {
        if (!text.startsWith("[Adblock")) return null
        return BlockList.parse(text).takeIf { it.ruleCount >= MIN_RULES }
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

    /**
     * The day in a list's "Last modified" line, as the caption shows it:
     * `24 Oct 2026` from `24 Oct 2026 21:50 UTC` (EasyList) and from
     * `Thu, 26 Nov 2026 22:00:47 GMT` (Peter Lowe's) alike.
     */
    fun displayDate(lastModified: String): String? = listDay(lastModified)?.text

    /**
     * The newest day among the lists' "Last modified" lines. A line without a
     * date is ignored, so a caption never shows an old list's day because a
     * newer, undated list happened to come first.
     */
    fun newestLastModified(values: Iterable<String>): String? = values
        .mapNotNull { value -> listDay(value)?.let { it.key to value } }
        .maxByOrNull { it.first }
        ?.second

    /** One list date, parsed from either header shape. */
    private data class ListDay(val year: Int, val month: Int, val day: Int, val name: String) {
        /** Orders day by day: `20261024`. */
        val key: Int get() = year * 10_000 + month * 100 + day
        val text: String get() = "$day $name $year"
    }

    private val monthNames = listOf(
        "jan", "feb", "mar", "apr", "may", "jun",
        "jul", "aug", "sep", "oct", "nov", "dec",
    )

    /**
     * The first `day month year` in a header line. The weekday and the time
     * around it are ignored.
     */
    private fun listDay(lastModified: String): ListDay? {
        // A header may double a space (`24  Oct 2026`): empty parts are not
        // fields, and an undated one must not shift the day out of reach.
        val parts = lastModified.split(' ', ',').filter { it.isNotEmpty() }
        if (parts.size < 3) return null
        for (index in 0..parts.size - 3) {
            val day = parts[index].toIntOrNull()?.takeIf { it in 1..31 } ?: continue
            val month = monthNames.indexOf(parts[index + 1].lowercase()).takeIf { it >= 0 } ?: continue
            val year = parts[index + 2].toIntOrNull()?.takeIf { it in 1000..9999 } ?: continue
            val name = parts[index + 1].lowercase().replaceFirstChar { it.uppercase() }
            return ListDay(year, month + 1, day, name)
        }
        return null
    }
}

/**
 * The app's content blocker: the switches, and the two lists once they are
 * loaded. Lists load in the background at app start; they update daily, and
 * the lists in use stay in place until a new copy is ready.
 */
object ContentBlocking {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var store: ContentBlockingStore? = null
    private val updateMutex = Mutex()
    private var observingForeground = false

    private val _settings = MutableStateFlow(ContentBlockingSettings())
    val settings: StateFlow<ContentBlockingSettings> = _settings.asStateFlow()

    private val _asked = MutableStateFlow(true)
    /** False until the setup question was answered. */
    val asked: StateFlow<Boolean> = _asked.asStateFlow()

    private val _lastModified = MutableStateFlow<String?>(null)
    /** The ad list's own date, for the caption in Settings. */
    val lastModified: StateFlow<String?> = _lastModified.asStateFlow()

    /** One parsed list per filter list id: a category can hold several lists. */
    @Volatile
    private var lists: Map<String, BlockList> = emptyMap()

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
        val store = ContentBlockingStore(app).also { store = it }
        _settings.value = store.load()
        _asked.value = store.asked
        scope.launch {
            try {
                loadLists(app)
            } finally {
                launchLoad.countDown()
            }
            updateIfDue(app, store)
        }
        observeForeground(app)
    }

    fun update(settings: ContentBlockingSettings) {
        _settings.value = settings
        store?.save(settings)
    }

    /** The answer to the setup question: the three switches, saved at once. */
    fun answerSetup(settings: ContentBlockingSettings) {
        update(settings)
        store?.asked = true
        _asked.value = true
    }

    /** The category that blocks [requestHost] on a page from [pageHost], if any. */
    fun blockedCategory(requestHost: String, pageHost: String?, settings: ContentBlockingSettings): BlockCategory? {
        // Asked on a WebView network thread, never the main one.
        if (launchLoad.count > 0 && (settings.ads || settings.trackers)) {
            launchLoad.await(LAUNCH_LOAD_WAIT_SECONDS, TimeUnit.SECONDS)
        }
        return blockingCategory(lists, requestHost, pageHost, settings)
    }

    /**
     * The element rules for a document as the cosmetic script reads them: a
     * JSON array of CSS chunks, or "[]" when nothing applies. [frameHost] picks
     * the site's own selectors; [pageHost] is the top page that the ads switch
     * and its own off switch are decided on.
     */
    fun cosmeticCSS(frameHost: String?, pageHost: String?, settings: ContentBlockingSettings): String =
        cosmeticCSS(cosmeticRules, frameHost, pageHost, settings)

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
        // Nothing to keep current while both list switches are off.
        val settings = _settings.value
        if (!settings.ads && !settings.trackers) return
        if (!updateMutex.tryLock()) return
        try {
            val now = System.currentTimeMillis()
            // Each list is decided alone: the one that failed is retried, the
            // one checked a minute ago waits for tomorrow.
            val due = FilterList.all.filter { FilterListUpdates.isDue(store.listState(it.id).checkedAt, now) }
            if (due.isEmpty()) return
            if (downloadDue(context, store, due, now)) loadLists(context)
        } finally {
            updateMutex.unlock()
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
            val target = downloadedFile(context, list)
            val state = store.listState(list.id)
            // Validators only count while the file they describe is there.
            val validators = if (target.exists()) state.validators else FilterListValidators.NONE
            when (val result = fetch(list.url, validators)) {
                FilterListDownload.NotModified ->
                    store.saveListState(list.id, state.copy(checkedAt = now))

                is FilterListDownload.Downloaded -> {
                    if (FilterListUpdates.accept(result.text) == null) continue
                    if (!replaceFile(target, result.text)) continue
                    store.saveListState(list.id, FilterListState(result.validators, now))
                    changed = true
                }

                FilterListDownload.Failed -> Unit
            }
        }
        return changed
    }

    private fun loadLists(context: Context) {
        val generation = loadGeneration.incrementAndGet()
        val loaded = HashMap<String, BlockList>()
        var cosmetic: CosmeticPayload? = null
        for (list in FilterList.all) {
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
                ?.let { FilterListUpdates.accept(it) }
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
            // The element rules come from the ad list's own chosen copy only.
            if (list.id == FilterList.EASYLIST.id) {
                cosmetic = CosmeticPayload(CosmeticFilters.parse(listOf(chosenText)))
            }
        }
        // A newer load started meanwhile: its results are the ones to keep.
        // The check and the writes share one lock, so a load that starts in
        // between can't be half-overwritten by this one.
        synchronized(publishLock) {
            if (generation != loadGeneration.get()) return
            // A list that can't be read keeps the one in memory, so blocking
            // never lapses while a new copy is prepared.
            lists = lists + loaded
            // The element rules are swapped only once the new ones are parsed,
            // so a failed read leaves the previous ones in use.
            cosmetic?.let { cosmeticRules = it }
            // Every loaded list counts, so the caption names the newest copy.
            _lastModified.value = FilterListUpdates.newestLastModified(
                lists.values.mapNotNull { it.lastModified },
            ) ?: _lastModified.value
        }
    }

    /** Writes next to the list and renames over the old copy, atomically. */
    private fun replaceFile(target: File, text: String): Boolean {
        target.parentFile?.mkdirs()
        val partial = File(target.parentFile, "${target.name}.part")
        val written = runCatching { partial.writeText(text) }.isSuccess
        if (written && partial.renameTo(target)) return true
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
): BlockCategory? {
    for ((id, list) in lists) {
        val filter = FilterList.byId[id] ?: continue
        if (settings.isOn(filter.category, pageHost) && list.blocks(requestHost, pageHost)) return filter.category
    }
    return null
}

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
