package de.kjell.zencompanion

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.viewinterop.AndroidView
import de.kjell.zencompanion.data.AccountStore
import de.kjell.zencompanion.data.BookmarksSource
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.DemoCatalog
import de.kjell.zencompanion.data.LocalBookmarks
import de.kjell.zencompanion.data.OnboardingStore
import de.kjell.zencompanion.data.SearchEssentialsSource
import de.kjell.zencompanion.data.SearchEssentialsStore
import de.kjell.zencompanion.data.SnapshotCache
import de.kjell.zencompanion.favicon.FaviconLoader
import de.kjell.zencompanion.favicon.FaviconResolver
import de.kjell.zencompanion.share.ShareActivity
import de.kjell.zencompanion.ui.AppViewModel
import de.kjell.zencompanion.ui.bookmarks.BookmarksExpansion
import de.kjell.zencompanion.ui.browser.BrowserPages
import de.kjell.zencompanion.ui.browser.PageSession
import de.kjell.zencompanion.widget.WidgetLink
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Puts the app into exactly the state a store screenshot shows. Debug builds
 * only, started with `--es storeScreenshot <scene>` by
 * `design/store-screenshots/run.py`, which clears the app's data first and
 * serves the demo pages. iOS: `StoreScreenshots` in `StoreScreenshots.swift`.
 */
internal object StoreScreenshots {
    enum class Scene(val value: String) {
        /** The browser on one page. */
        BROWSER("browser"),

        /** The tab switcher with four pages. */
        TABS("tabs"),

        /** The "Personal" space. */
        SPACES("spaces"),

        /** A new tab with the keyboard up. */
        SEARCH("search"),

        /** A link's preview over the page it is in. */
        PEEK("peek"),

        /** The share sheet over another app's page. */
        SHARE("share"),

        /** The app's own bookmarks. */
        BOOKMARKS("bookmarks"),
        ;

        /** The screen is one plain web page, without any of the app's own controls. */
        val isPlainPage: Boolean get() = this == SHARE
    }

    private const val EXTRA = "storeScreenshot"
    private const val READY_FILE = "store-screenshot-ready"
    private const val SERVER = "http://127.0.0.1:8765"
    private const val SPACE_ID = "demo-space-personal"
    private const val ESSENTIALS = "demo-container-personal"
    private const val MAGAZINE = "https://rumlune.com/"
    private const val HOUSE = "https://avenhus.com/"
    private const val TABLE = "https://bordlune.com/"
    private const val PAINT = "https://okerlo.com/"
    private val demoHosts = listOf(MAGAZINE, HOUSE, TABLE, PAINT).mapNotNull { Uri.parse(it).host }

    @Volatile var scene: Scene? = null
        private set

    /** False once the sample data could not be written: the script then stops. */
    @Volatile private var seeded = true

    /** False once a page did not load in time: the script then stops. */
    private var allLoaded = true

    /** Call before any screen reads a store: the app then starts on this state. */
    fun prepare(context: Context, intent: Intent?) {
        // Only the app the script builds for itself: a start of the normal
        // debug app by any other app must never wipe its data.
        if (!BuildConfig.DEBUG || !BuildConfig.APPLICATION_ID.endsWith(".screenshots")) return
        val name = intent?.getStringExtra(EXTRA) ?: return
        scene = Scene.entries.firstOrNull { it.value == name } ?: return
        File(context.cacheDir, READY_FILE).delete()

        SnapshotCache.deleteCachedSnapshot(context)
        SnapshotCache.cache(DemoCatalog.snapshot)
        SnapshotCache.setLastSpaceId(context, SPACE_ID)
        // Without the demo account the app would start signed out: no picture then.
        seeded = runCatching { AccountStore.save(context, DemoCatalog.account) }.isSuccess
        OnboardingStore(context).markCompleted()
        BrowserSettings.setBookmarkSourceEnabled(context, BookmarksSource.LOCAL, true)
        BrowserSettings.setBookmarkSourceEnabled(context, BookmarksSource.ZEN, true)
        // The search shows the same essentials as the "Personal" space.
        SearchEssentialsStore.load(context)
        SearchEssentialsStore.setSource(context, SearchEssentialsSource.ZEN)
        SearchEssentialsStore.setContainer(context, ESSENTIALS)
        LocalBookmarks.start(context)
        addBookmarks()
    }

    private fun addBookmarks() {
        LocalBookmarks.items.value.filter { it.parentId == null }.forEach { LocalBookmarks.delete(it.id) }
        val lighting = LocalBookmarks.addFolder("Lighting")?.id ?: return
        LocalBookmarks.addBookmark("https://lamptwist.com", "Lamps | LampTwist", lighting)
        LocalBookmarks.addBookmark("https://www.artemide.com/en", "Artemide", lighting)
        LocalBookmarks.addBookmark(
            "https://www.louispoulsen.com/en/c/indoor-lighting/pendants/ph-5",
            "PH 5 | Louis Poulsen",
            lighting,
        )
        val living = LocalBookmarks.addFolder("Living room")?.id
        LocalBookmarks.addBookmark("https://hem.com", "Sofas | Hem", living)
        LocalBookmarks.addBookmark("https://lick.com", "Paint and wallpaper | Lick")
        LocalBookmarks.addBookmark("https://www.pamono.com/sideboards", "Vintage sideboards | Pamono")
        LocalBookmarks.addBookmark("https://www.houzz.com", "Houzz")
        LocalBookmarks.addBookmark("https://www.architecturaldigest.com", "Architectural Digest")
        BookmarksExpansion.set(BookmarksSource.LOCAL, setOf(lighting))
    }

    /** Opens what the scene shows, then tells the script it can take the picture. */
    suspend fun run(context: Context, viewModel: AppViewModel) {
        val scene = scene ?: return
        if (scene.isPlainPage) return
        val pages = BrowserPages.shared(context, viewModel.browserRepository)

        suspend fun open(url: String) {
            viewModel.openLinkFromAnotherApp(url)
            delay(500)
            allLoaded = loaded { pages.active } && allLoaded
            // The page's photos are drawn by now: take its picture for the tab switcher.
            delay(3_000)
            pages.active?.let(pages::capture)
        }

        delay(1_500)
        loadIcons()
        when (scene) {
            Scene.BROWSER -> open(MAGAZINE)
            Scene.TABS -> {
                for (url in listOf(PAINT, HOUSE, TABLE, MAGAZINE)) open(url)
                // Swiped back one tab on the address bar: the deck then has
                // cards on both sides of the one in focus.
                pages.beginSwitching()
                pages.store.neighbours().first?.let { pages.activate(it.id) }
                delay(1_000)
                viewModel.openWidgetLink(WidgetLink.Tabs)
            }
            Scene.SPACES -> viewModel.openWidgetLink(WidgetLink.Space(SPACE_ID))
            Scene.SEARCH -> {
                viewModel.openWidgetLink(WidgetLink.Search)
                // The keyboard takes a while to come up the first time.
                delay(5_000)
            }
            Scene.PEEK -> {
                open(HOUSE)
                val screen = context.resources.displayMetrics
                pages.active?.let {
                    pages.peekLink(TABLE, it, Offset(screen.widthPixels * 0.5f, screen.heightPixels * 0.7f))
                }
                allLoaded = loaded { pages.peek } && allLoaded
            }
            Scene.BOOKMARKS -> viewModel.openWidgetLink(WidgetLink.Bookmarks)
            Scene.SHARE -> Unit
        }
        delay(3_000)
        if (seeded && allLoaded) markReady(context)
    }

    /** Every icon a picture can show, so none is taken with gaps. */
    private suspend fun loadIcons() = coroutineScope {
        val all = DemoCatalog.snapshot
        val shown = all.copy(
            spaces = all.spaces.filter { it.id == SPACE_ID },
            essentials = all.essentials.filterKeys { it == ESSENTIALS },
        )
        for (icon in FaviconResolver.requests(shown)) {
            launch { FaviconLoader.image(icon.pageURL, icon.directURL, icon.dataURL) }
        }
        for (url in LocalBookmarks.items.value.mapNotNull { it.url }) {
            launch { FaviconLoader.image(url, null) }
        }
    }

    private suspend fun loaded(session: () -> PageSession?): Boolean {
        for (attempt in 0 until 150) {
            val view = session()?.webView
            if (view != null && view.progress == 100 && view.url?.startsWith("https") == true) return true
            delay(100)
        }
        return false
    }

    private fun markReady(context: Context) {
        scene?.let { File(context.cacheDir, READY_FILE).writeText(it.value) }
    }

    // The demo pages, which live only on the Mac that takes the pictures

    /**
     * The file behind a demo page's address; null for every other request.
     * A demo file the Mac cannot serve is an error, never the real site.
     */
    fun response(url: Uri): WebResourceResponse? {
        if (scene == null) return null
        val host = url.host?.takeIf { it in demoHosts } ?: return null
        val path = url.path.orEmpty().trimStart('/').ifEmpty { "index.html" }
        return runCatching {
            val connection = URL("$SERVER/$host/$path").openConnection() as HttpURLConnection
            val type = connection.contentType.orEmpty().substringBefore(';')
            WebResourceResponse(type, "utf-8", connection.inputStream)
        }.getOrElse {
            WebResourceResponse("text/plain", "utf-8", 502, "Bad Gateway", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }

    /** Off the main thread. The icon of a demo page; null for every other address. */
    fun icon(pageURL: String): Bitmap? {
        if (scene == null) return null
        val host = runCatching { Uri.parse(pageURL).host }.getOrNull()?.takeIf { it in demoHosts } ?: return null
        return runCatching { URL("$SERVER/$host/icon.png").openStream().use(BitmapFactory::decodeStream) }.getOrNull()
    }

    /**
     * A web page alone on the screen: the other app a link is shared from.
     */
    @Composable
    fun PlainPage() {
        if (scene == null) return
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?,
                        ): WebResourceResponse? = request?.url?.let(::response)

                        override fun onPageFinished(view: WebView, url: String?) {
                            view.postDelayed({ share(context) }, 1_000)
                            view.postDelayed({ markReady(context) }, 5_000)
                        }
                    }
                    loadUrl(PAINT)
                }
            },
        )
    }

    private fun share(context: Context) {
        context.startActivity(
            Intent(context, ShareActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, PAINT)
                .putExtra(Intent.EXTRA_SUBJECT, "Ochre No. 7 | Okerlo"),
        )
    }
}
