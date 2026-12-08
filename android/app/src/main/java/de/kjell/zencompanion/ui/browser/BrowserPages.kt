package de.kjell.zencompanion.ui.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import de.kjell.zencompanion.data.BrowserHistory
import de.kjell.zencompanion.data.BrowserSettings
import de.kjell.zencompanion.data.ContentBlocking
import de.kjell.zencompanion.data.InMemorySiteTranslationRules
import de.kjell.zencompanion.data.KeptPageLifetime
import de.kjell.zencompanion.data.OpenPage
import de.kjell.zencompanion.data.OpenPagesStore
import de.kjell.zencompanion.data.SitePermissionStore
import de.kjell.zencompanion.data.SitePermissions
import de.kjell.zencompanion.data.SiteTranslationRule
import de.kjell.zencompanion.data.SiteTranslationRules
import de.kjell.zencompanion.data.SiteTranslationRulesStore
import de.kjell.zencompanion.data.historyAddress
import de.kjell.zencompanion.sync.ZenSpaces
import de.kjell.zencompanion.ui.BrowserRepository
import de.kjell.zencompanion.ui.browser.translation.PageTranslationFactory
import de.kjell.zencompanion.ui.browser.translation.PageTranslator
import de.kjell.zencompanion.ui.components.openURLInApp
import de.kjell.zencompanion.ui.screens.pageHost
import de.kjell.zencompanion.util.PageTitle
import de.kjell.zencompanion.util.moveOver
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener

private const val TITLE_LOOKUP_MS = 1_000L

/** How long a preview's throwaway popup WebView may wait for an address. */
private const val POPUP_SHIM_MS = 2_000L

/** Pictures a hair off a card's shape are of it: the page and its card are cut alike. */
private const val PICTURE_SHAPE_TOLERANCE = 0.03f

/** Whether a picture of [width]×[height] is of the shape [otherWidth]×[otherHeight]. */
internal fun pictureMatches(width: Float, height: Float, otherWidth: Float, otherHeight: Float): Boolean {
    if (width <= 0f || height <= 0f || otherWidth <= 0f || otherHeight <= 0f) return false
    return abs(width / height - otherWidth / otherHeight) <= PICTURE_SHAPE_TOLERANCE
}

/**
 * Whether every one of [pixels] is [colour]: a WebView asked for its picture
 * before it has drawn since it changed size gives one flat field, white over
 * all of it. That is not the page and must never replace a picture of it.
 */
internal fun pictureIsFlat(pixels: IntArray, colour: Int): Boolean = pixels.all { it == colour }

/**
 * A tapped link to an app's site, offered to the reader once "Ask before
 * opening apps" is on: the window it opens shows the question, so the page
 * that replaces the current one is where the reader sees it.
 */
data class AppOffer(val label: String?, val url: Uri)

/** A long article takes longer to extract than a title to look up. */
private const val READER_EXTRACTION_MS = 5_000L

/**
 * The live side of one open page: its chrome state, its blocking and, while it
 * is awake, its WebView. Survives the Activity, so a theme change or a rotation
 * only rebuilds the WebView from [history].
 */
class PageSession(
    val id: String,
    val viewModel: MiniBrowserViewModel,
    /** The address a page without history loads when it first gets a WebView. */
    var startUrl: String,
    translationFactory: PageTranslationFactory,
    /** The pages' scope: a translation outlives a rotation, like the page. */
    translationScope: CoroutineScope,
    /**
     * Whether this page's tab is the active one. The download question is only
     * shown on the page on screen, so it is asked when the run would claim the
     * pair; [PageSession.onScreen] says nothing covers its view then.
     */
    isActive: () -> Boolean = { true },
) {
    private val main = Handler(Looper.getMainLooper())
    val blocker: PageBlocker = run {
        lateinit var created: PageBlocker
        created = PageBlocker { generation, count ->
            main.post { if (generation == created.generation) viewModel.onBlockedCountChange(count) }
        }
        created
    }

    var webView by mutableStateOf<WebView?>(null)
    /**
     * A title the page changed after it loaded. WebChromeClient reports a
     * title only while the document loads, so the page script's translated
     * title reaches the bar through here instead. The WebView sets it.
     */
    var onLateTitle: ((String) -> Unit)? = null
    /**
     * The page's view is on screen: its tab is active and the tab overview is
     * closed. The active page stays composed behind the overview, so being the
     * active tab alone does not make the download question showable. The page
     * stack keeps it current; true until the first frame says otherwise.
     */
    @Volatile
    var onScreen: Boolean = true
    /**
     * This page's translation. Alive as long as the page, so a rotation or a
     * sleeping page keeps what it was translated into.
     */
    val translation: PageTranslator = translationFactory.translator(
        translationScope,
        { webView },
        onPageTitle = { title -> onLateTitle?.invoke(title) },
        isActive = isActive,
        // The claim point reads both: the tab has to be active and the page
        // itself uncovered, since the overview or the reader can open while
        // preparing. The same reader-aware condition guards the dialog.
        isVisible = { onScreen && viewModel.state.value.readerArticle == null },
        // A request that waited behind an undo is replayed only while the
        // site still allows it; another tab may have marked it Never.
        currentSiteRule = {
            val url = webView?.url ?: viewModel.state.value.currentUrl
            pageHost(url)?.let(translationRules::rule) ?: SiteTranslationRule.DEFAULT
        },
        // The address the page shows now: the site's cache is keyed by it, so
        // Back, a reload and the site's next page read what this one learned.
        // A private page has no site there: what it reads must not reach the
        // cache that normal pages share, so it keeps nothing.
        site = {
            if (isPrivate) null else pageHost(webView?.url ?: viewModel.state.value.currentUrl)
        },
        // The page's host, private or not: the tab remembers the site it
        // translated, and that memory is its own, never written down.
        siteHost = { pageHost(webView?.url ?: viewModel.state.value.currentUrl) },
        // Find reads its own match count off the page, so a run has to cover
        // all of it while the bar is up, not only what is on screen.
        isFinding = { viewModel.state.value.findVisible },
    )
    /** The page as it last looked, for the overview. */
    var shot by mutableStateOf<ImageBitmap?>(null)
    /**
     * The picture from the screen's other shape. The screen can turn while the
     * page sleeps, and a sleeping page cannot be drawn again; this is what its
     * card showed on the shape it is turning back to.
     */
    var shotAlt: ImageBitmap? = null
    /** Bumped when [shot] is let go, so a load still under way does not bring it back. */
    var shotGeneration = 0
    /**
     * A card out of range asked for its picture to go while the picture was
     * still in memory or on its way to disk. Main thread only.
     */
    var shotDropWanted = false
    /** True when [shot] is the picture on disk, so letting go of it loses nothing. */
    var shotStored = false
    /** Bumped each time the WebView first draws a new page (onPageCommitVisible). */
    var paintCount by mutableIntStateOf(0)
    /** Bumped to reload after a blocking change. */
    var blockingReload by mutableIntStateOf(0)
    /** A crashed renderer takes its WebView with it; a new key builds a fresh one. */
    var webViewGeneration by mutableIntStateOf(0)
    /** Scroll offset to put back after a reload finishes. */
    var reloadScroll: Int? = null
    /** The back and forward list while the page has no WebView. */
    var history: Bundle? = null
    /** A kept page's history file has been read into [history], or never needs to be. */
    var historyLoaded = false
    /** `window.open` waiting for this page's WebView. */
    var pendingPopup: Message? = null
    /**
     * A link chosen while the page slept. It is newer than what the page was
     * showing, so it loads on top of the restored back/forward list (Back then
     * returns to the page the reader left), not in place of it.
     */
    var wakeLoad: String? = null
    /**
     * The page's first address, held until the content-blocking question is
     * answered, so the page never loads before the reader's choice is known.
     */
    var deferredStartUrl: String? = null
    /** A new page goes straight into the address field, once. */
    var opensWithSearch = false
    /**
     * A new page flying in from the deck is in its search already, but the
     * keyboard and the sheet wait until it has landed: the keyboard would stop
     * the flight dead.
     */
    var holdsSearch by mutableStateOf(false)
    /** Private: see [OpenPage.privateProfile]. */
    var privateProfile by mutableStateOf<String?>(null)
        private set
    val isPrivate: Boolean get() = privateProfile != null
    /** A private page's answers: its own, in memory only. */
    private var privateAnswers: SitePermissionStore? = null
    /** The same for the page's translation rules. */
    private var privateTranslationRules: SiteTranslationRules? = null

    fun makePrivate(profile: String?) {
        privateProfile = profile
        privateAnswers = null
        privateTranslationRules = null
    }

    /** The phone's answers, or this private page's own. */
    val permissions: SitePermissionStore
        get() = if (isPrivate) privateAnswers ?: SitePermissionStore().also { privateAnswers = it } else SitePermissions
    /**
     * The phone's translation rules, or this private page's own: a private page
     * reads nothing from the saved ones and writes nothing back. The global
     * settings (target language, automatic) still apply to it.
     */
    val translationRules: SiteTranslationRules
        get() = if (isPrivate) {
            privateTranslationRules ?: InMemorySiteTranslationRules().also { privateTranslationRules = it }
        } else {
            SiteTranslationRulesStore
        }
    /** The address last put in the history, so a reload or a wake is no new visit. */
    var lastVisit: String? = null
    /** The page's open questions, oldest first. Shown while it is on screen. */
    val prompts = mutableStateListOf<BrowserPrompt>()

    /** The WebView is gone: its questions end with it. */
    fun dismissPrompts() {
        val open = prompts.toList()
        prompts.clear()
        open.forEach(BrowserPrompt::dismiss)
    }

    /**
     * A popup (`target=_blank`, `window.open`) opened inside a preview loads
     * into the preview itself: it has no second page to become.
     */
    fun openPopupInPlace(message: Message) {
        val view = webView ?: return
        val hit = view.hitTestResult
        val target = hit?.extra?.trim().orEmpty()
        if (hit?.type == WebView.HitTestResult.SRC_ANCHOR_TYPE && target.isNotEmpty()) {
            view.loadUrl(target)
            return
        }
        // A script's window.open has no link to read. The message gets a
        // throwaway WebView that hands its first address back to this page.
        // Nothing else owns it and a blank popup never delivers an address, so
        // it goes as soon as it has done its job; the timeout is the backstop
        // for one that never navigates at all. Posted through a handler because
        // a view that was never attached runs a `post` only once it is.
        val shim = WebView(view.context)
        var gone = false
        val dropShim = Runnable {
            if (gone) return@Runnable
            gone = true
            runCatching { shim.destroy() }
        }
        shim.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view2: WebView?, request: WebResourceRequest?): Boolean {
                request?.url?.toString()?.let(view::loadUrl)
                main.post(dropShim)
                return true
            }
        }
        (message.obj as? WebView.WebViewTransport)?.webView = shim
        message.sendToTarget()
        main.postDelayed(dropShim, POPUP_SHIM_MS)
    }

    init {
        viewModel.documentTitle = documentTitle@{
            val view = webView ?: return@documentTitle null
            // A WebView destroyed in the meantime never answers, and the pin
            // waiting on it must still save with the title it already has.
            withTimeoutOrNull(TITLE_LOOKUP_MS) {
                suspendCancellableCoroutine { continuation ->
                    view.post {
                        if (!continuation.isActive) return@post
                        view.evaluateJavascript(PageTitle.DOCUMENT_TITLE_SCRIPT) { raw ->
                            if (continuation.isActive) {
                                continuation.resume(PageTitle.pickJsPayload(raw, view.url))
                            }
                        }
                    }
                }
            }
        }
        viewModel.readerPayload = reader@{
            val view = webView ?: return@reader null
            // Same as the title: a WebView destroyed mid-request never answers,
            // and the reader must not stay loading for good.
            withTimeoutOrNull(READER_EXTRACTION_MS) {
                suspendCancellableCoroutine { continuation ->
                    view.post {
                        if (!continuation.isActive) return@post
                        view.evaluateJavascript(ReaderExtractor.jsonScript) { raw ->
                            if (!continuation.isActive) return@evaluateJavascript
                            val payload = runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull()
                            continuation.resume(payload)
                        }
                    }
                }
            }
        }
    }
}

/**
 * What a preview was opened from. A tab in the spaces opens as a page; a link
 * long-pressed in a page takes over that page instead.
 */
sealed interface PeekOrigin {
    data object Space : PeekOrigin
    data class Link(val session: PageSession) : PeekOrigin
}

/**
 * The open pages' WebViews and chrome state, on top of [store].
 *
 * The pages live here and not in the browser screen, so they outlast it, the
 * way tabs outlast a browser window. Only
 * the most recently used pages hold a WebView, listed in [live]; the others
 * sleep with their history and wake when they are shown.
 */
class BrowserPages(
    private val context: Context,
    val store: OpenPagesStore,
    private val repository: BrowserRepository,
) {
    private val sessions = HashMap<String, PageSession>()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One translation per page, built here so its engine loads once. */
    private val translationFactory = PageTranslationFactory(context)

    /**
     * Translation runs with the pages, not the screen: a rotation does not stop
     * it. Made on first use, so pages that never translate never touch Main.
     */
    private val translationScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }

    /** One write at a time, so two can't share a temp file or outrun a delete. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** The sessions that hold a WebView, the one on screen included. */
    val live = mutableStateListOf<PageSession>()

    /** Most recently used last; decides which WebView goes next. */
    private val recent = ArrayList<PageSession>()

    /** The session on screen. Compose state, so a swipe can end in one frame. */
    var active by mutableStateOf<PageSession?>(null)
        private set

    /**
     * A page was opened before the content-blocking question was answered.
     * The question belongs in front of it, and its first address waits for the
     * answer (see [open] and [blockingAnswerGiven]).
     */
    var waitsForBlockingAnswer by mutableStateOf(false)
        private set

    /**
     * A tab from a space, floating over the spaces as a preview instead of
     * opening. It is not an open page: it never enters [store], never appears
     * in the tab switcher and is never saved, so it either goes or becomes a
     * real page.
     */
    var peek by mutableStateOf<PageSession?>(null)
        private set

    /** Where the preview came from, so its controls know what opening means. */
    var peekOrigin by mutableStateOf<PeekOrigin?>(null)
        private set

    /**
     * Where the finger held the link that raised the preview, in window
     * pixels: the card grows out of it and shrinks back into it.
     */
    var peekAnchor by mutableStateOf<androidx.compose.ui.geometry.Offset?>(null)
        private set

    private var spaces: List<ZenSpaces.ZenSpace> = emptyList()
    private var currentSpaceId: String = ""

    /** Whether the app has an account right now: no pin path runs without one. */
    private var signedIn: Boolean = true

    /** The Settings defaults a page made from now on starts with. */
    private var desktopSiteDefault: Boolean
    private var pageZoomDefault: Float

    /** Told when a page's WebView goes, so the files it was reading end too. */
    var onPageLeft: ((String) -> Unit)? = null

    init {
        // Read once, here, so a page made during the first composition (the
        // overview's cards) already carries the stored choices; the settings
        // effect only has to follow them from then on.
        val defaults = BrowserDefaults.pageDefaults(
            desktopSite = BrowserSettings.getRequestDesktopSite(context),
            storedZoomPercent = BrowserSettings.getPageZoom(context),
        )
        desktopSiteDefault = defaults.requestsDesktopSite
        pageZoomDefault = defaults.pageZoom
        // Private pages that stayed, on a WebView that has since lost its
        // profiles (an older one put back): they cannot open privately, so
        // they close rather than load into the phone's own data. Before the
        // removal callback is set: nothing of them is in memory yet, and
        // there is no profile to delete without profile support.
        if (store.privateProfiles().isNotEmpty() && !PrivateBrowsing.isSupported) {
            store.pages.value.filter { it.isPrivate }.forEach { store.close(it.id) }
        }
        store.onPageRemoved = { id ->
            live.removeAll { it.id == id }
            recent.removeAll { it.id == id }
            // A closed page's translation ends with it: no engine left holding
            // models for text that can never come.
            sessions.remove(id)?.translation?.reset()
            shotBitmaps.remove(id)
            // A private page takes its website data with it, however it went.
            PrivateBrowsing.releaseAllExcept(profilesInUse())
        }
        PrivateBrowsing.startUp(store.privateProfiles())
    }

    /** The account came or went; every page's pin path follows it. */
    fun setSignedIn(signedIn: Boolean) {
        this.signedIn = signedIn
    }

    /**
     * The Settings display defaults for pages opened from now on. Neither
     * reaches a page already open: "Request desktop site" and Page zoom only
     * start a new page. A page keeps its own zoom and desktop choice for its
     * lifetime, and a kept page brings them back after a restart.
     */
    fun updateDisplayDefaults(desktopSite: Boolean, pageZoom: Float) {
        desktopSiteDefault = desktopSite
        pageZoomDefault = pageZoom
    }

    /** The spaces a pin can go to, as the browser opens. */
    fun updateSpaces(spaces: List<ZenSpaces.ZenSpace>, currentSpaceId: String) {
        this.spaces = spaces
        this.currentSpaceId = currentSpaceId
        sessions.values.forEach { it.viewModel.updateSpaces(spaces, currentSpaceId) }
        peek?.viewModel?.updateSpaces(spaces, currentSpaceId)
    }

    fun session(id: String): PageSession? {
        sessions[id]?.let { return it }
        val page = store.page(id) ?: return null
        return makeSession(page).also { sessions[id] = it }
    }

    private fun makeSession(page: OpenPage): PageSession {
        // A kept page comes back at the zoom it was left at; one from a build
        // that saved none starts at the Settings level, as a new page does.
        val zoom = BrowserDefaults.pageZoom(page.zoom, pageZoomDefault)
        // Same for the page's desktop choice: the Settings default only starts
        // a page, so a restart never flips an open page into desktop mode.
        val desktop = BrowserDefaults.pageDesktop(page.desktop, desktopSiteDefault)
        val viewModel = MiniBrowserViewModel(
            repository = repository,
            initialUrl = page.url.ifEmpty { null },
            initialTitle = page.title,
            spaces = spaces,
            currentSpaceId = currentSpaceId,
            isSignedIn = { signedIn },
            initialDesktopSite = desktop,
            initialPageZoom = zoom,
        )
        val id = page.id
        viewModel.onPageChange = { url, title -> store.update(id, url, title) }
        // The page's zoom stays with it: the menu's own changes are written
        // down, so a restart and a fresh WebView bring the same zoom back.
        viewModel.onPageZoomChange = { next -> store.updateZoom(id, next) }
        if (page.zoom == null) store.updateZoom(id, zoom)
        // The desktop choice stays with the page the same way.
        viewModel.onPageDesktopChange = { next -> store.updateDesktop(id, next) }
        if (page.desktop == null) store.updateDesktop(id, desktop)
        viewModel.onPinStarted = { url -> store.markPinned(id, url) }
        viewModel.onPinFailed = { store.unmarkPinned(id) }
        viewModel.onPinned = { url ->
            store.pinned(id, url, PageTitle::sameDocument)
            sessions[id]?.let(::holdReleasedShot)
        }
        val session = PageSession(
            id,
            viewModel,
            page.url,
            translationFactory,
            translationScope,
            // The download question is only shown on the page on screen.
            isActive = { active?.id == id },
        )
        session.makePrivate(page.privateProfile)
        if (page.isKept) {
            // The history file is read once a WebView asks for it ([takeHistory]).
            // Coming back to a page is not visiting it again.
            session.lastVisit = historyAddress(page.url)
        }
        return session
    }

    /** Opens a page and puts it on screen. */
    fun open(
        url: String?,
        title: String? = null,
        openedFromSpace: Boolean = false,
        openerId: String? = null,
        popup: Message? = null,
        appOffer: AppOffer? = null,
        /** A private preview kept as a page stays on the profile it browsed on. */
        profile: String? = null,
        /** False: the page joins beside its opener and the browser slides to it. */
        activates: Boolean = true,
    ): PageSession {
        if (activates) leaveScreen(store.activeId.value)
        // A page opened from a private one is private too, with data of its
        // own. A popup shares its opener's: its sign-in is for that page.
        val privateProfile = profile ?: openerId?.let(store::page)?.privateProfile?.let {
            if (popup != null) it else PrivateBrowsing.newProfile()
        }
        // The first page waits for the blocking answer before it loads, however
        // it was opened: from the browser's own "+", a history entry, a sent
        // tab. Its card can still come in, so the question stands over it.
        val waitsForAnswer = !ContentBlocking.asked.value
        val page = store.open(
            if (waitsForAnswer) "" else url.orEmpty(),
            title.orEmpty(),
            openedFromSpace,
            openerId,
            privateProfile,
            activates,
        )
        val session = makeSession(page)
        session.pendingPopup = popup
        session.opensWithSearch = url.isNullOrEmpty() && popup == null
        if (waitsForAnswer) {
            waitsForBlockingAnswer = true
            if (!url.isNullOrEmpty()) session.deferredStartUrl = url
        }
        sessions[page.id] = session
        // The app was offered on the page that opened this one, where the
        // reader could no longer see it: offer it here instead.
        appOffer?.let { offer ->
            session.viewModel.onExternalAppRequested(offer.label) {
                if (!openURLInApp(context, offer.url)) session.viewModel.onLinkUnavailable()
            }
        }
        bringLive(session)
        syncActive()
        return session
    }

    /**
     * The blocking question is answered. The first address of every page that
     * waited for it loads now, with the reader's choice already in place.
     */
    fun blockingAnswerGiven() {
        if (!waitsForBlockingAnswer) return
        waitsForBlockingAnswer = false
        sessions.values.toList().forEach { session ->
            val url = session.deferredStartUrl ?: return@forEach
            session.deferredStartUrl = null
            val view = session.webView
            if (view != null) {
                AppLoadClock.mark(view)
                view.loadUrl(url)
            } else {
                // Its WebView is not built yet; it reads [PageSession.startUrl]
                // when it is.
                session.startUrl = url
            }
        }
    }

    /**
     * Shows [url] as a preview. A preview already up goes. It loads right
     * away, so opening it needs no second request.
     */
    fun startPeek(
        url: String,
        title: String? = null,
        origin: PeekOrigin = PeekOrigin.Space,
        anchor: androidx.compose.ui.geometry.Offset? = null,
    ) {
        endPeek()
        val id = "peek-${System.nanoTime()}"
        val viewModel = MiniBrowserViewModel(
            repository = repository,
            initialUrl = url,
            initialTitle = title,
            spaces = spaces,
            currentSpaceId = currentSpaceId,
            isSignedIn = { signedIn },
            initialDesktopSite = desktopSiteDefault,
            initialPageZoom = pageZoomDefault,
        )
        val session = PageSession(id, viewModel, url, translationFactory, translationScope)
        session.opensWithSearch = false
        // A link from a private page is previewed privately, in that page's
        // own profile, so it sees the same sign-ins and leaves nothing behind.
        (origin as? PeekOrigin.Link)?.let { session.makePrivate(it.session.privateProfile) }
        peek = session
        peekOrigin = origin
        peekAnchor = anchor
    }

    /**
     * Lets the preview go: its WebView is released and nothing stays behind.
     * No history is saved, no page is kept and nothing is persisted.
     */
    fun endPeek() {
        val session = peek ?: return
        peek = null
        peekOrigin = null
        peekAnchor = null
        session.viewModel.commitPendingPinSave()
        session.webView?.pausePage()
        // A private preview kept its page's profile alive; with both gone, the
        // profile's website data goes too.
        if (session.privateProfile != null) PrivateBrowsing.releaseAllExcept(profilesInUse())
    }

    /**
     * The private profiles still needed: the pages' own and the preview's, so
     * a preview outliving the page it came from keeps that page's sign-ins.
     */
    private fun profilesInUse(): Set<String> =
        store.privateProfiles() + listOfNotNull(peek?.privateProfile)

    /**
     * Opens the preview as a real page. It joins the pages at the front and
     * the browser puts it on screen. The preview's WebView is released and the
     * page loads its current address again, so it is always a page the store
     * knows and can keep.
     */
    fun openPeekAsPage(inNewTab: Boolean = false): PageSession? {
        val session = peek ?: return null
        val url = session.webView?.url
            ?: session.viewModel.state.value.currentUrl.ifEmpty { session.startUrl }
        val title = session.viewModel.state.value.currentTitle
        // A link's preview becomes a page beside the one it was pressed in, as
        // a link opened in a new page does: Back returns there.
        val openerId = (peekOrigin as? PeekOrigin.Link)?.session?.id?.takeIf { store.page(it) != null }
        peek = null
        peekOrigin = null
        peekAnchor = null
        session.webView?.pausePage()
        // A private preview keeps its own profile, so the page it becomes still
        // has the sign-ins it browsed with. A public one stays public.
        // No history here: the page records its visit the way every page does,
        // once its own load succeeds. A load that fails is no visit.
        // In a new tab, from the page on screen: the tab joins right of it and
        // the browser slides over to it, as a swipe on the bar would.
        val slides = inNewTab && openerId != null && openerId == store.activeId.value
        if (slides) beginSwitching()
        val page = open(
            url,
            title,
            openedFromSpace = false,
            openerId = openerId,
            profile = session.privateProfile,
            activates = !slides,
        )
        if (slides) slideTarget = page.id
        return page
    }

    /**
     * A tab the browser slides to from the page on screen, the way the bar's
     * swipe does. The browser takes it and runs the slide.
     */
    var slideTarget by mutableStateOf<String?>(null)

    /**
     * A link preview taken into the page it was pressed in: that page becomes
     * the link, on the same page, so the open pages do not grow.
     *
     * When that page is gone (a sync snapshot closed it while the card was up)
     * the link becomes a page of its own instead, so it is never dropped into a
     * page that no longer exists and the browser is never left blank.
     *
     * @return true when the preview became a page of its own, which the browser
     * then has to show.
     */
    fun openPeekInPlace(): Boolean = openPeekInPlaceNow()

    /**
     * The first half of taking a link's preview into its page: the page starts
     * loading the link while the card, grown over the whole screen, still
     * covers it. The caller ends the preview once the page shows it, so the
     * reader never sees the page reload. Null when there was no such page and
     * the preview was opened the plain way.
     */
    fun beginOpeningPeekInPlace(): PageSession? {
        val origin = peekOrigin as? PeekOrigin.Link
        val preview = peek
        val url = preview?.webView?.url
            ?: preview?.viewModel?.state?.value?.currentUrl?.ifEmpty { null }
            ?: preview?.startUrl
        if (origin == null || store.page(origin.session.id) == null || url.isNullOrEmpty()) {
            openPeekInPlaceNow()
            return null
        }
        val opener = origin.session
        if (active?.id != opener.id) activate(opener.id)
        val view = opener.webView
        if (view != null) view.loadUrl(url) else opener.wakeLoad = url
        return opener
    }

    private fun openPeekInPlaceNow(): Boolean {
        val origin = peekOrigin as? PeekOrigin.Link
        val preview = peek
        val url = preview?.webView?.url
            ?: preview?.viewModel?.state?.value?.currentUrl
            ?: preview?.startUrl
        if (origin == null || store.page(origin.session.id) == null) {
            return openPeekAsPage() != null
        }
        endPeek()
        val opener = origin.session
        // The page that becomes the link is the one the reader is on, awake
        // before it takes the new address.
        if (active?.id != opener.id) activate(opener.id)
        if (!url.isNullOrEmpty()) {
            // A page still asleep has no WebView yet. It restores its own
            // back/forward list as it wakes, so the link is left for the wake:
            // loaded on top of that list, as an awake loadUrl would.
            val view = opener.webView
            if (view != null) view.loadUrl(url) else opener.wakeLoad = url
        }
        return false
    }

    /**
     * A long press on a link. From a page it peeks the link over the browser;
     * inside the preview it loads there, so the reader can go on browsing it.
     */
    fun peekLink(url: String, from: PageSession, at: androidx.compose.ui.geometry.Offset? = null) {
        if (peek === from) {
            from.webView?.loadUrl(url)
            return
        }
        startPeek(url, title = null, origin = PeekOrigin.Link(from), anchor = at)
    }

    fun activate(id: String) {
        val current = store.activeId.value
        if (current != id) leaveScreen(current)
        store.activate(id)
        session(id)?.let(::bringLive)
        syncActive()
    }

    private fun syncActive() {
        active = store.activeId.value?.let(::session)
    }

    /** The page leaves the screen: its sound stops and its pin goes through. */
    private fun leaveScreen(id: String?) {
        val session = id?.let { sessions[it] } ?: return
        // Off screen at once, even before the next frame says so: the download
        // question may not be claimed by a page the reader has left.
        session.onScreen = false
        // A link armed for a wake that never came does not wait for a later one.
        session.wakeLoad = null
        session.viewModel.commitPendingPinSave()
        session.viewModel.collapseMenu()
        saveHistory(session)
        session.webView?.pausePage()
    }

    private fun bringLive(session: PageSession) {
        if (session !in live) live.add(session)
        recent.remove(session)
        recent.add(session)
        session.webView?.onResume()
        while (live.size > LIVE_LIMIT) {
            val oldest = recent.firstOrNull { it in live && it.id != store.activeId.value } ?: break
            recent.remove(oldest)
            live.remove(oldest)
        }
    }

    private val settling = Handler(Looper.getMainLooper())

    /** A swipe started: the order holds until the user settles on a page. */
    fun beginSwitching() {
        settling.removeCallbacksAndMessages(null)
        store.beginSwitching()
    }

    /** A swipe ended. A page stayed on for a moment becomes the most recent one. */
    fun finishSwitching(afterMs: Long = SETTLE_MS) {
        settling.removeCallbacksAndMessages(null)
        settling.postDelayed({ store.releaseSwitchingOrder() }, afterMs)
    }

    /** A page was chosen in the deck: it is the current one at once. */
    fun releaseSwitchingOrder() {
        settling.removeCallbacksAndMessages(null)
        store.releaseSwitchingOrder()
    }

    /** Wakes the pages beside the active one, so they follow the finger as real pages. */
    fun prepareNeighbours() {
        val (previous, next) = store.neighbours()
        listOfNotNull(previous, next).forEach { page ->
            session(page.id)?.let { session ->
                // The swipe shows this picture until the woken page paints.
                loadShot(session)
                if (session !in live) live.add(session)
                recent.remove(session)
                recent.add(0, session)
                session.webView?.onResume()
            }
        }
        active?.let(::capture)
    }

    fun close(id: String) {
        store.close(id)?.let { next -> session(next)?.let(::bringLive) }
        syncActive()
    }

    /**
     * A page that never loaded (a blank new tab) is taken away without an
     * archive entry: it did not close, it was never anything.
     */
    fun discard(id: String) {
        store.discard(id)?.let { next -> session(next)?.let(::bringLive) }
        syncActive()
    }

    /**
     * Turns a new page private or back. Its WebView belongs to the other
     * profile, so a fresh one takes its place.
     */
    fun setPrivate(session: PageSession, isPrivate: Boolean) {
        if (session.isPrivate == isPrivate || !PrivateBrowsing.isSupported) return
        val profile = if (isPrivate) PrivateBrowsing.newProfile() else null
        session.makePrivate(profile)
        store.setPrivate(session.id, profile)
        session.webViewGeneration++
        if (!isPrivate) PrivateBrowsing.releaseAllExcept(profilesInUse())
    }

    fun closeAll() {
        // Every page's translation ends before its session goes: closing all
        // pages is not a reset, so nothing of the old tab stays on the scope.
        sessions.values.forEach { it.translation.reset() }
        store.closeAll()
        live.clear()
        recent.clear()
        sessions.clear()
        // Nothing of the pages stays in memory either: this is the reader
        // closing every page, not a sign-out.
        shotBitmaps.clear()
        syncActive()
    }

    /** Back on a page a link opened, with no history left in it. */
    fun canReturnToOpener(id: String): Boolean = store.page(id)?.openerId != null

    /** Called as a WebView goes: a kept page's history stays with the page. */
    fun webViewReleased(session: PageSession, view: WebView) {
        if (session.webView === view) {
            session.dismissPrompts()
            saveHistory(session)
            // The document goes with this view: no engine may stay holding
            // models for messages a page without a view cannot send.
            session.translation.reset()
            session.webView = null
            // A file the page was still reading has nowhere to land now.
            onPageLeft?.invoke(session.id)
        }
    }

    /**
     * The renderer of [session]'s page is gone. The view is still the session's
     * here, so the engine is looking at the document that just died: it ends
     * with it instead of waiting for it to come back.
     */
    fun rendererGone(session: PageSession) {
        session.translation.reset()
        session.webView = null
        session.webViewGeneration++
    }

    /**
     * The browser is closing. What happens to each page is the store's call.
     * [captured]: the page on screen was already shot while it still showed —
     * once the browser has slid away its WebView is off the window and would
     * draw blank.
     */
    fun leaveBrowser(captured: Boolean = false) {
        if (!captured) active?.let { capture(it) }
        sessions.values.forEach {
            it.viewModel.commitPendingPinSave()
            saveHistory(it)
            it.webView?.pausePage()
        }
        store.endSession(::exit)
        // Kept pages let go of their WebViews; the history is saved on release.
        live.clear()
        recent.clear()
        syncActive()
        keptShotsToDisk()
    }

    /**
     * The app is going to the background and may not come back, but no page
     * leaves the screen: a pin still waiting to save goes through, every page's
     * history is written, and the pages that stay are saved as they are.
     */
    fun saveStayingPages() {
        sessions.values.forEach {
            it.viewModel.commitPendingPinSave()
            saveHistory(it)
        }
        store.promote(::exit)
    }

    /** A page that stays is saved now: the app can end without saying so. */
    fun pageLoaded(session: PageSession) {
        store.promote(session.id, ::exit)
        saveHistory(session)
        recordVisit(session)
    }

    /** A page that changes its address without loading, as single-page sites do. */
    fun pageAddressChanged(session: PageSession) {
        if (!session.viewModel.state.value.isLoading) recordVisit(session)
    }

    private fun recordVisit(session: PageSession) {
        // A preview is not a page: it writes no history until it becomes one
        // (see openPeekAsPage).
        if (session.isPrivate || peek === session) return
        val state = session.viewModel.state.value
        val address = historyAddress(session.webView?.url) ?: return
        // A failed load also ends in `onPageFinished`.
        if (state.pageError != null || address == session.lastVisit) return
        session.lastVisit = address
        BrowserHistory.record(address, state.currentTitle)
    }

    /** Titles often arrive after the page has finished. */
    fun pageTitleChanged(session: PageSession) {
        if (session.isPrivate) return
        val address = session.lastVisit ?: return
        if (historyAddress(session.webView?.url) != address) return
        BrowserHistory.updateTitle(address, session.viewModel.state.value.currentTitle)
    }

    /** The app went to the background and may not come back. */
    fun appWentToBackground() {
        store.promote(::exit)
        store.markActiveUsed()
        BrowserHistory.saveNow()
        sessions.values.forEach(::saveHistory)
        keptShotsToDisk()
    }

    fun closeExpired() {
        store.closeExpired(BrowserSettings.getKeptPageLifetime(context))
    }

    fun lifetime(): KeptPageLifetime = BrowserSettings.getKeptPageLifetime(context)

    private fun exit(page: OpenPage): OpenPagesStore.PageExit {
        val session = sessions[page.id]
        val state = session?.viewModel?.state?.value
        return OpenPagesStore.PageExit(
            failed = state?.pageError != null,
            pinnedHere = PageTitle.sameDocument(page.pinnedUrl.orEmpty(), page.url),
            browsedAway = session?.webView?.canGoBack() ?: (state?.canGoBack == true),
        )
    }

    // MARK: - History

    /** Reads a kept page's history file, once, if nothing newer is in memory. */
    private fun loadHistory(session: PageSession) {
        if (session.historyLoaded) return
        session.historyLoaded = true
        if (session.history == null && store.page(session.id)?.isKept == true) {
            session.history = readHistory(store.historyFile(session.id))
        }
    }

    /** The back and forward list a new WebView starts from; the WebView holds it from then on. */
    fun takeHistory(session: PageSession): Bundle? {
        loadHistory(session)
        return session.history.also { session.history = null }
    }

    /** Takes the WebView's back and forward list while it still has one. */
    fun saveHistory(session: PageSession) {
        val view = session.webView
        // A sleeping page holds what its WebView gave up. One whose history
        // was never read has nothing here: its file is already current.
        val bundle = if (view != null) {
            Bundle().takeIf { runCatching { view.saveState(it) }.getOrNull() != null }
        } else {
            session.history
        } ?: return
        session.history = bundle
        if (store.page(session.id)?.isKept == true) {
            val file = store.historyFile(session.id)
            writeKept(session.id, file) { writeHistory(file, bundle) }
        }
    }

    /** Nothing of a page outlasts its keeping, whichever comes first. */
    private fun writeKept(id: String, file: File, write: () -> Unit) =
        writes.launch {
            if (store.page(id)?.isKept != true) return@launch
            write()
            if (store.page(id)?.isKept != true) file.delete()
        }

    // MARK: - Pictures

    /**
     * Draws what the page shows right now. Only the WebView is drawn, so the
     * bar and menus never end up in it.
     */
    fun capture(session: PageSession) {
        drawShot(session)
    }

    /**
     * Draws the page into [session.shot], and says whether a picture was kept.
     *
     * A WebView asked for its picture right after the screen turned has not
     * laid out at the new size yet and draws one flat colour, usually white;
     * storing that made the card white until the screen turned back. When the
     * card already has a picture, this one is left alone instead, and the
     * caller may ask again a moment later.
     */
    private fun drawShot(session: PageSession): Boolean {
        val view = session.webView ?: return false
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0) return false
        val scale = minOf(1f, SHOT_WIDTH_PX.toFloat() / width)
        val bitmap = runCatching {
            Bitmap.createBitmap((width * scale).toInt(), (height * scale).toInt(), Bitmap.Config.RGB_565)
        }.getOrNull() ?: return false
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.scale(scale, scale)
        // A WebView draws in page coordinates; move to what is on screen.
        canvas.translate(-view.scrollX.toFloat(), -view.scrollY.toFloat())
        runCatching { view.draw(canvas) }
        // Nothing drawn yet: the card keeps the picture it has rather than
        // trade it for a blank. A page with no picture at all still gets this
        // one, since there is nothing better for it to show.
        if (session.shot != null && bitmap.isFlatColour()) return false
        // The screen turned: the picture the card was showing is of the other
        // shape, and the one being drawn is of this one. Keep both, so a page
        // that is asleep by the time it turns back can still show that shape.
        session.shot?.let { held ->
            if (!pictureMatches(held.width.toFloat(), held.height.toFloat(), width.toFloat(), height.toFloat())) {
                session.shotAlt = held
            }
        }
        session.shot = bitmap.asImageBitmap()
        session.shotStored = false
        if (store.page(session.id)?.isKept == true) {
            writeShot(session.id, bitmap)
            // On its way to disk: the map is for pages that are not kept.
            shotBitmaps.remove(session.id)
        } else {
            shotBitmaps[session.id] = bitmap
        }
        return true
    }

    /**
     * Whether [this] is one colour over all of it. Read a row at a time so a
     * page with one line of text is never taken for blank.
     */
    private fun Bitmap.isFlatColour(): Boolean {
        val row = IntArray(width)
        getPixels(row, 0, width, 0, 0, width, 1)
        val colour = row[0]
        for (y in 0 until height) {
            if (y > 0) getPixels(row, 0, width, 0, y, width, 1)
            if (!pictureIsFlat(row, colour)) return false
        }
        return true
    }

    /**
     * The pictures of pages that are not kept, so a page kept later can still
     * store its own. A kept page's picture leaves as it is queued for writing.
     */
    private val shotBitmaps = HashMap<String, Bitmap>()

    /** Picture writes queued or running, per page: until done the disk may be behind. */
    private val shotWrites = HashMap<String, Int>()

    private fun keptShotsToDisk() {
        val kept = store.pages.value.filter { it.isKept }.map { it.id }.toSet()
        shotBitmaps.filterKeys { it in kept }.forEach { (id, bitmap) -> writeShot(id, bitmap) }
        shotBitmaps.keys.removeAll(kept)
        shotBitmaps.keys.retainAll(sessions.keys)
    }

    /** A page pinned into a space has lost its file: its picture waits here in case it stays again. */
    private fun holdReleasedShot(session: PageSession) {
        if (store.page(session.id)?.isKept == true || session.id in shotBitmaps) return
        val shot = session.shot ?: return
        shotBitmaps[session.id] = shot.asAndroidBitmap()
        // The file goes with the release, so the picture in memory is no disk copy.
        session.shotStored = false
    }

    private fun writeShot(id: String, bitmap: Bitmap) {
        val target = store.snapshotFile(id)
        shotWrites[id] = (shotWrites[id] ?: 0) + 1
        // Whether this write put this very picture on disk. One that fails
        // leaves the older file behind, so the card keeps the newer picture.
        var written = false
        writeKept(id, target) {
            written = runCatching {
                target.parentFile?.mkdirs()
                val temp = File(target.path + ".tmp")
                val compressed = temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 72, it) }
                compressed && temp.moveOver(target)
            }.getOrDefault(false)
        }.invokeOnCompletion {
            launchOnMain {
                val left = (shotWrites[id] ?: 1) - 1
                if (left > 0) {
                    shotWrites[id] = left
                } else {
                    shotWrites.remove(id)
                    sessions[id]?.shotStored = written
                    // The card asked to drop its picture during the write and
                    // nothing else calls it: it can go only if the disk now
                    // holds what the page shows.
                    if (written) sessions[id]?.takeIf { it.shotDropWanted }?.let(::dropShot)
                }
            }
        }
    }

    /** Loads the stored picture of a page that has none in memory. */
    fun loadShot(session: PageSession) {
        // Back in range: a drop wanted earlier is no longer wanted.
        session.shotDropWanted = false
        if (session.shot != null) return
        val file = store.snapshotFile(session.id)
        if (!file.exists()) return
        val generation = session.shotGeneration
        io.launch {
            // Pictures are opaque: 565 needs half the memory at the same size.
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            val image = runCatching { BitmapFactory.decodeFile(file.path, options) }.getOrNull() ?: return@launch
            launchOnMain {
                // Let go again while it loaded: the card is no longer near.
                if (session.shot == null && session.shotGeneration == generation) {
                    session.shot = image.asImageBitmap()
                    session.shotStored = true
                }
            }
        }
    }

    /**
     * A card far from the deck's focus lets go of its picture, but only when
     * the disk can give it back: the page is kept, its picture is written and
     * no newer one is on its way. The page on screen and pages with a WebView
     * keep theirs.
     */
    fun dropShot(session: PageSession) {
        val id = session.id
        // Nothing to drop: the card keeps its picture on purpose, or has none
        // on disk to load again later.
        if (id == store.activeId.value || session.webView != null) {
            session.shotDropWanted = false
            return
        }
        if (store.page(id)?.isKept != true) {
            session.shotDropWanted = false
            return
        }
        // Still in memory or on its way to disk. Nothing calls this again when
        // the write ends, so remember the wish and finish it there.
        if (id in shotBitmaps || id in shotWrites) {
            session.shotDropWanted = true
            return
        }
        session.shotDropWanted = false
        if (session.shot != null && !(session.shotStored && store.snapshotFile(id).exists())) return
        session.shotGeneration++
        session.shot = null
        session.shotAlt = null
        session.shotStored = false
    }

    /**
     * The deck's cards changed shape (the screen turned): every page's picture
     * is of the shape it had and would be squeezed into the new card, showing
     * its content at the wrong scale. A page that still holds a view is drawn
     * again at the size it has now. One that does not is asleep — the spaces
     * put the browser's pages to sleep when they open — so nothing can draw it
     * again; it shows the picture it had on the shape the card has now, if it
     * kept one, rather than the other shape squeezed thin.
     *
     * A view is not asked for its picture with the card: the WebView lays out
     * at the new size a moment after the screen turns, and one drawn before
     * that gives a flat white frame, which used to become the page's picture.
     * The picture is taken once the view has the card's shape, and again if it
     * still came out blank.
     */
    suspend fun refreshShots(cardWidthPx: Float, cardHeightPx: Float) {
        if (cardWidthPx <= 0f || cardHeightPx <= 0f) return
        val redraw = ArrayList<PageSession>()
        sessions.values.forEach { session ->
            val shot = session.shot ?: return@forEach
            if (pictureMatches(shot.width.toFloat(), shot.height.toFloat(), cardWidthPx, cardHeightPx)) {
                return@forEach
            }
            // Whether the view has laid out at the new size yet says nothing
            // here: the turn reaches this call before the WebView has it, and
            // a page with a view is drawn again either way, after the wait
            // below. Only a page with no view at all shows its other picture.
            if (session.webView != null) redraw += session else showSleepingShot(session, cardWidthPx, cardHeightPx)
        }
        var tries = 0
        while (redraw.isNotEmpty() && tries < TURN_SHOT_TRIES) {
            delay(if (tries == 0) TURN_LAYOUT_MS else TURN_SHOT_RETRY_MS)
            // A session leaves the list once its picture is stored; one whose
            // view is still at the old size waits for the next try.
            redraw.retainAll { session ->
                val view = session.webView
                if (view == null) {
                    // Fell asleep while waiting: nothing can draw it any more.
                    showSleepingShot(session, cardWidthPx, cardHeightPx)
                    return@retainAll false
                }
                if (view.width <= 0 || view.height <= 0) return@retainAll true
                if (!pictureMatches(view.width.toFloat(), view.height.toFloat(), cardWidthPx, cardHeightPx)) {
                    return@retainAll true
                }
                !drawShot(session)
            }
            tries++
        }
        // A view that never came back gives the card its other shape's picture
        // rather than the old one squeezed thin.
        redraw.forEach { showSleepingShot(it, cardWidthPx, cardHeightPx) }
    }

    /**
     * A page the deck cannot draw again shows the picture it kept of this
     * shape, if it has one. Both pictures stay: a turn back finds the one it
     * needs. The screen's picture also goes to disk, so a cold start on this
     * shape comes back to the picture that fits it.
     */
    private fun showSleepingShot(session: PageSession, cardWidthPx: Float, cardHeightPx: Float) {
        val shot = session.shot ?: return
        val alt = session.shotAlt ?: return
        if (!pictureMatches(alt.width.toFloat(), alt.height.toFloat(), cardWidthPx, cardHeightPx)) return
        session.shotAlt = shot
        session.shot = alt
        session.shotStored = false
        if (store.page(session.id)?.isKept == true) writeShot(session.id, alt.asAndroidBitmap())
    }

    private fun launchOnMain(block: () -> Unit) {
        Handler(Looper.getMainLooper()).post(block)
    }

    companion object {
        /** Pages with a live WebView, the one on screen included. */
        const val LIVE_LIMIT = 4

        /** How long a page swiped to has to stay on to count as the current one. */
        private const val SETTLE_MS = 3_000L

        /** The same hold after a card is chosen, short enough not to feel stuck. */
        const val CHOSEN_SETTLE_MS = 1_500L

        /** Sharp enough to stand in for the whole page while it zooms. */
        private const val SHOT_WIDTH_PX = 720

        /** How long the WebView takes to lay out at the new size after a turn. */
        private const val TURN_LAYOUT_MS = 500L

        /** Wait between tries at a picture the page had not drawn yet. */
        private const val TURN_SHOT_RETRY_MS = 250L

        /** How often a turned card's picture is asked for before its old one stays. */
        private const val TURN_SHOT_TRIES = 6

        @Volatile private var shared: BrowserPages? = null

        fun shared(context: Context, repository: BrowserRepository): BrowserPages =
            shared ?: synchronized(this) {
                shared ?: BrowserPages(
                    context.applicationContext,
                    OpenPagesStore.shared(context),
                    repository,
                ).also { shared = it }
            }

        private fun writeHistory(file: File, bundle: Bundle) {
            runCatching {
                file.parentFile?.mkdirs()
                val temp = File(file.path + ".tmp")
                temp.writeBytes(encodeHistory(bundle))
                temp.moveOver(file)
            }
        }

        private fun readHistory(file: File): Bundle? {
            if (!file.exists()) return null
            return runCatching { decodeHistory(file.readBytes()) }.getOrNull()
        }

        /**
         * `saveState` fills a Bundle with one byte array. The array is written
         * as it is, so nothing depends on how a Bundle is stored; a file the
         * WebView no longer accepts just reopens the page at its address.
         */
        private fun encodeHistory(bundle: Bundle): ByteArray {
            val out = ByteArrayOutputStream()
            DataOutputStream(out).use { data ->
                val entries = bundle.keySet().mapNotNull { key ->
                    @Suppress("DEPRECATION")
                    (bundle.get(key) as? ByteArray)?.let { key to it }
                }
                data.writeInt(entries.size)
                for ((key, value) in entries) {
                    data.writeUTF(key)
                    data.writeInt(value.size)
                    data.write(value)
                }
            }
            return out.toByteArray()
        }

        private fun decodeHistory(raw: ByteArray): Bundle {
            val bundle = Bundle()
            DataInputStream(ByteArrayInputStream(raw)).use { data ->
                repeat(data.readInt()) {
                    val key = data.readUTF()
                    val value = ByteArray(data.readInt())
                    data.readFully(value)
                    bundle.putByteArray(key, value)
                }
            }
            return bundle
        }
    }
}

/** The page leaves the screen: sound and video stop with it. */
internal fun WebView.pausePage() {
    evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){m.pause()})", null)
    onPause()
}
