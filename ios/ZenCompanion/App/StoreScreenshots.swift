#if DEBUG
import Network
import SwiftUI
import WebKit

/// Puts the app into exactly the state a store screenshot shows. Debug builds
/// only, started with `-storeScreenshot <scene>` by
/// `design/store-screenshots/run.py`, which also serves the demo pages.
///
/// Every start begins from the same place: sample account, fixed settings,
/// only our own pages open, our own bookmarks. Nothing of an earlier run is left.
///
/// Android port: `StoreScreenshots` in `StoreScreenshots.kt`.
@MainActor
enum StoreScreenshots {
    enum Scene: String {
        /// The browser on one page.
        case browser
        /// The tab switcher with four pages.
        case tabs
        /// The "Personal" space.
        case spaces
        /// A new tab with the keyboard up.
        case search
        /// A link's preview over the page it is in.
        case peek
        /// The sample data only: the share sheet is opened from Safari.
        case share
        /// The app's own bookmarks.
        case bookmarks
    }

    static let scene = UserDefaults.standard.string(forKey: "storeScreenshot").flatMap(Scene.init(rawValue:))

    private static let port = 8765
    private static let spaceID = "demo-space-personal"
    private static let essentials = "demo-container-personal"
    private static let magazine = URL(string: "https://rumlune.com/")!
    private static let house = URL(string: "https://avenhus.com/")!
    private static let table = URL(string: "https://bordlune.com/")!
    private static let paint = URL(string: "https://okerlo.com/")!
    private static let openFolderID = "screenshot-lighting"

    /// False once the sample data or a page did not get in place.
    private static var seeded = true

    /// The bookmark folders that start open.
    static var openFolders: Set<String> { scene == nil ? [] : [openFolderID] }

    // MARK: - Before the first screen

    /// Call before any store is read: the screens then start on this state.
    static func prepare() {
        // A normal start ends what a screenshot run left for the share sheet.
        guard scene != nil else {
            AppGroup.defaults.removeObject(forKey: FaviconLoader.demoIconsKey)
            return
        }
        try? FileManager.default.removeItem(at: readyFile)

        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        try? FileManager.default.removeItem(at: support.appendingPathComponent("OpenPages"))

        SpacesSyncService.deleteCachedSnapshot()
        SpacesSyncService.cache(DemoCatalog.snapshot)
        // Sample data that could not be written means no picture: the script then stops.
        do { try AccountStore.save(DemoCatalog.account) } catch { seeded = false }
        setPreferences()
        setBookmarks()

        // The demo pages answer under their own names, through the script's
        // proxy. Everything else keeps its normal way to the network.
        var proxy = ProxyConfiguration(
            httpCONNECTProxy: .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(integerLiteral: UInt16(port)))
        )
        proxy.matchDomains = [magazine, house, table, paint].compactMap { $0.host() }
        WKWebsiteDataStore.default().proxyConfigurations = [proxy]
    }

    private static func setPreferences() {
        let preferences = AppServices.preferences
        for key in [
            PreferenceKeys.essentialsColumns, PreferenceKeys.spacesFullScreen, PreferenceKeys.pageZoom,
            PreferenceKeys.forceDark, PreferenceKeys.requestDesktopSite, PreferenceKeys.saveKind,
            PreferenceKeys.linkPreviews, PreferenceKeys.keptPageLifetime, PreferenceKeys.openSpaceLinksExternally,
            PreferenceKeys.openIntoSearch, PreferenceKeys.translationAuto, PreferenceKeys.searchEssentialsCustom
        ] {
            preferences.remove(key, scope: .standard)
            preferences.remove(key, scope: .appGroup)
        }
        for key in [
            PreferenceKeys.didCompleteBrowserOnboarding, PreferenceKeys.didDismissSyncSetupHint,
            PreferenceKeys.didRequestReview, PreferenceKeys.searchEssentialsEnabled
        ] {
            preferences.setBool(true, key, scope: .standard)
        }
        preferences.setString(TabLayout.appSwitcher.rawValue, PreferenceKeys.tabLayout, scope: .standard)
        preferences.setString(BrowserControlsMode.standard.rawValue, PreferenceKeys.browserControlsMode, scope: .standard)
        LaunchDestination.tabs.store(in: preferences)
        // The search shows the same essentials as the "Personal" space.
        preferences.setString(SearchEssentialsSource.zen.rawValue, PreferenceKeys.searchEssentialsSource, scope: .standard)
        preferences.setString(essentials, PreferenceKeys.searchEssentialsContainer, scope: .standard)
        preferences.setString(spaceID, PreferenceKeys.lastSpaceId, scope: .appGroup)
        BookmarksSaving.setEnabled(.local, true)
        BookmarksSaving.setEnabled(.zen, true)
        AppGroup.defaults.set("http://127.0.0.1:\(port)", forKey: FaviconLoader.demoIconsKey)
        AppGroup.defaults.set(false, forKey: LiveShareSession.lastShareModeKey)
    }

    private static func setBookmarks() {
        func page(_ title: String, _ url: String, in folder: String? = nil) -> BookmarkItem {
            BookmarkItem(id: url, kind: .bookmark, title: title, url: url, parentId: folder, dateAdded: 0)
        }
        func folder(_ id: String, _ title: String) -> BookmarkItem {
            BookmarkItem(id: id, kind: .folder, title: title, url: nil, parentId: nil, dateAdded: 0)
        }
        let living = "screenshot-living"
        let items = [
            folder(openFolderID, "Lighting"),
            page("Lamps | LampTwist", "https://lamptwist.com", in: openFolderID),
            page("Artemide", "https://www.artemide.com/en", in: openFolderID),
            page("PH 5 | Louis Poulsen", "https://www.louispoulsen.com/en/c/indoor-lighting/pendants/ph-5", in: openFolderID),
            folder(living, "Living room"),
            page("Sofas | Hem", "https://hem.com", in: living),
            page("Paint and wallpaper | Lick", "https://lick.com"),
            page("Vintage sideboards | Pamono", "https://www.pamono.com/sideboards"),
            page("Houzz", "https://www.houzz.com"),
            page("Architectural Digest", "https://www.architecturaldigest.com")
        ]
        do { try LocalBookmarksStore.shared.rewrite { $0 = items } } catch { seeded = false }
    }

    // MARK: - Once the home screen is up

    /// Opens what the scene shows, then tells the script it can take the picture.
    static func run() async {
        guard let scene else { return }
        // The spaces load first: they decide what the browser can offer.
        await pause(1.5)
        await loadIcons()
        switch scene {
        case .browser:
            await open(magazine)
        case .tabs:
            for url in [paint, house, table, magazine] { await open(url) }
            // Swiped back one tab on the address bar: the deck then has cards
            // on both sides of the one in focus.
            let pages = OpenPagesStore.shared
            pages.beginSwitching()
            if let previous = pages.neighbours.previous { pages.activate(previous.id) }
            await pause(1)
            LinkArrival.arrived.send(.widget(.tabs))
        case .spaces:
            LinkArrival.arrived.send(.widget(.space(id: spaceID)))
        case .search:
            LinkArrival.arrived.send(.widget(.search))
        case .peek:
            await open(house)
            guard let page = OpenPagesStore.shared.active?.model else { seeded = false; break }
            let size = UIScreen.main.bounds.size
            OpenPagesStore.shared.peekLink(table, from: page, at: CGPoint(x: size.width * 0.5, y: size.height * 0.7))
            if !(await loaded(OpenPagesStore.shared.peek)) { seeded = false }
        case .share:
            break
        case .bookmarks:
            LinkArrival.arrived.send(.widget(.bookmarks))
        }
        await pause(2.5)
        if seeded { markReady(scene) }
    }

    /// Every icon a picture can show, so none is taken with gaps.
    private static func loadIcons() async {
        var shown = DemoCatalog.snapshot
        shown.spaces.removeAll { $0.id != spaceID }
        shown.essentials = shown.essentials.filter { $0.key == essentials }
        let icons = FaviconResolver.requests(in: shown)
        await withTaskGroup(of: Void.self) { group in
            for icon in icons {
                group.addTask {
                    _ = await FaviconLoader.shared.image(
                        pageURL: icon.pageURL, directURL: icon.directURL, dataURL: icon.dataURL
                    )
                }
            }
            for url in LocalBookmarksStore.shared.items().compactMap(\.url) {
                group.addTask { _ = await FaviconLoader.shared.image(pageURL: url, directURL: nil) }
            }
        }
    }

    private static func open(_ url: URL) async {
        LinkArrival.arrived.send(.page(url))
        await pause(0.3)
        if !(await loaded(OpenPagesStore.shared.active?.model)) { seeded = false }
        // The page's photos are drawn by now: take its picture for the tab switcher.
        await pause(3)
        if let page = OpenPagesStore.shared.active { await OpenPagesStore.shared.capture(page) }
    }

    private static func loaded(_ model: MiniBrowserModel?) async -> Bool {
        for _ in 0..<150 {
            if let view = model?.webView, !view.isLoading, view.url != nil { return true }
            await pause(0.1)
        }
        return false
    }

    private static var readyFile: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("store-screenshot-ready")
    }

    private static func markReady(_ scene: Scene) {
        try? Data(scene.rawValue.utf8).write(to: readyFile)
    }

    private static func pause(_ seconds: Double) async {
        try? await Task.sleep(for: .seconds(seconds))
    }
}
#endif
