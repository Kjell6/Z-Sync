import SwiftUI

/// The browser's search layer, made of its own parts: the essentials grid,
/// the suggestion rows, the native field and the close circle. On the
/// onboarding it is one rounded glass sheet with room under the field.
struct SearchLayerMock: View {
    var essentials: [SearchEssential]
    var text: String
    var rows: [AddressSuggestion]
    /// The keyboard up, on the same glass under the field.
    var keyboard = false

    @Environment(\.colorScheme) private var scheme

    init(essentials: [SearchEssential], text: String, rows: [AddressSuggestion], keyboard: Bool = false) {
        self.essentials = essentials
        self.text = text
        self.rows = rows
        self.keyboard = keyboard
        // The memory cache lets go of icons when the app goes to the
        // background; put back any that went before the tiles draw.
        Self.seedIcons()
    }

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(spacing: 4) {
            if rows.isEmpty {
                SearchEssentialsGrid(essentials: essentials, tileHeight: 50)
                    .searchEssentialsInsets()
                    .transition(.opacity)
            } else {
                VStack(spacing: 0) {
                    ForEach(Array(rows.enumerated()), id: \.element.id) { index, row in
                        AddressSuggestionRowLabel(row: row, typed: text, ink: ink)
                            .overlay(alignment: .trailing) {
                                Image(systemName: "arrow.up.right")
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundStyle(ink.opacity(0.5))
                                    .frame(width: 44, height: 44)
                            }
                            .overlay(alignment: .bottom) {
                                if index < rows.count - 1 { AddressSuggestionDivider() }
                            }
                            .transition(.opacity)
                    }
                }
                .padding(.top, 4)
                .transition(.opacity)
            }
            HStack(spacing: 8) {
                NativeAddressField(
                    text: .constant(text),
                    placeholder: String(localized: "browser.search_placeholder"),
                    ink: UIColor(ink),
                    caret: UIColor.tintColor,
                    isFocused: false,
                    onSubmit: {},
                    onFocusChange: { _ in }
                )
                .padding(.leading, 16)
                .padding(.trailing, 2)
                .frame(height: MiniBrowserChromeMetrics.navBarHeight)
                .floatingGlassCapsule()
                AddressCloseCircle(ink: ink, action: {})
            }
            if keyboard {
                KeyboardMock()
                    .padding(.horizontal, -10)
                    .padding(.top, 8)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, MiniBrowserChromeMetrics.searchSheetTopInset)
        .padding(.bottom, keyboard ? 10 : 22)
        .background {
            let shape = RoundedRectangle(cornerRadius: 40, style: .continuous)
            if #available(iOS 26.0, *) {
                Color.clear
                    .glassEffect(.regular, in: shape)
                    .shadow(color: .black.opacity(0.14), radius: 20, y: 6)
            } else {
                shape.fill(.ultraThinMaterial)
                    .shadow(color: .black.opacity(0.14), radius: 18, y: 6)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }

    static func essential(_ url: String, _ title: String) -> SearchEssential {
        SearchEssential(custom: CustomEssential(id: title, url: url, title: title))
    }

    /// Six well-known sites, each with its icon in the app bundle.
    private static let sites: [(url: String, title: String, icon: String)] = [
        ("https://www.youtube.com", "YouTube", "fav-youtube"),
        ("https://en.wikipedia.org", "Wikipedia", "fav-wikipedia"),
        ("https://github.com", "GitHub", "fav-github"),
        ("https://www.reddit.com", "Reddit", "fav-reddit"),
        ("https://www.nytimes.com", "NYTimes", "fav-nytimes"),
        ("https://discord.com", "Discord", "fav-discord"),
    ]

    static let coolSites: [SearchEssential] = sites.map { essential($0.url, $0.title) }

    static func seedIcons() {
        for site in sites where FaviconLoader.shared.cached(pageURL: site.url, directURL: nil) == nil {
            if let image = UIImage(named: site.icon) {
                FaviconLoader.shared.seed(image, pageURL: site.url)
            }
        }
    }
}

/// A phone screen without the phone: the page at screen size, rounded like
/// the display, scaled into its space.
struct MockScreen<Content: View>: View {
    var size: CGSize = MockScreenSize.screen
    @ViewBuilder var content: () -> Content

    var body: some View {
        OnboardingFitScaled(size: size) {
            content()
                .frame(width: size.width, height: size.height)
                .clipShape(RoundedRectangle(cornerRadius: 54, style: .continuous))
                .shadow(color: .black.opacity(0.18), radius: 30, y: 14)
        }
    }
}

/// The previews' screen: wider and less tall than a phone, so the scenes
/// read better at the small size they get.
enum MockScreenSize {
    static let screen = CGSize(width: 400, height: 620)
    static var width: CGFloat { screen.width }
    static var height: CGFloat { screen.height }
}

/// A finger on the screen.
struct MockFingertip: View {
    /// White where what it touches is dark.
    var color: Color = .black

    var body: some View {
        Circle()
            .fill(color.opacity(0.22))
            .frame(width: 54, height: 54)
            .background(Circle().fill(color.opacity(0.08)).padding(-12))
    }
}

/// The northern lights over a dark ridge, drawn instead of a photo so it
/// stays sharp at every size.
private struct AuroraPicture: View {
    private static let stars: [CGPoint] = [
        CGPoint(x: 0.08, y: 0.12), CGPoint(x: 0.22, y: 0.30), CGPoint(x: 0.35, y: 0.08),
        CGPoint(x: 0.52, y: 0.20), CGPoint(x: 0.66, y: 0.06), CGPoint(x: 0.81, y: 0.24),
        CGPoint(x: 0.93, y: 0.10), CGPoint(x: 0.44, y: 0.38), CGPoint(x: 0.12, y: 0.46),
    ]

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height
            ZStack {
                LinearGradient(
                    colors: [
                        Color(red: 0.02, green: 0.04, blue: 0.13),
                        Color(red: 0.04, green: 0.14, blue: 0.22),
                        Color(red: 0.08, green: 0.25, blue: 0.29),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                ForEach(Array(Self.stars.enumerated()), id: \.offset) { _, star in
                    Circle()
                        .fill(Color.white.opacity(0.8))
                        .frame(width: max(1, w * 0.006), height: max(1, w * 0.006))
                        .position(x: star.x * w, y: star.y * h)
                }
                band(Color(red: 0.36, green: 0.96, blue: 0.62), w: w * 0.85, h: h * 0.26, x: -w * 0.1, y: -h * 0.02, angle: -16, blur: w * 0.06, opacity: 0.9)
                band(Color(red: 0.28, green: 0.86, blue: 0.78), w: w * 0.6, h: h * 0.18, x: w * 0.24, y: -h * 0.16, angle: -26, blur: w * 0.05, opacity: 0.75)
                band(Color(red: 0.64, green: 0.42, blue: 0.96), w: w * 0.55, h: h * 0.14, x: w * 0.18, y: -h * 0.3, angle: -12, blur: w * 0.06, opacity: 0.55)
                Ridge().fill(Color(red: 0.01, green: 0.03, blue: 0.07))
            }
        }
        .clipped()
    }

    private func band(_ color: Color, w: CGFloat, h: CGFloat, x: CGFloat, y: CGFloat, angle: Double, blur: CGFloat, opacity: Double) -> some View {
        Ellipse()
            .fill(color)
            .frame(width: w, height: h)
            .rotationEffect(.degrees(angle))
            .offset(x: x, y: y)
            .blur(radius: blur)
            .opacity(opacity)
    }

    private struct Ridge: Shape {
        func path(in rect: CGRect) -> Path {
            var path = Path()
            let w = rect.width
            let h = rect.height
            path.move(to: CGPoint(x: 0, y: h * 0.78))
            path.addLine(to: CGPoint(x: w * 0.18, y: h * 0.66))
            path.addLine(to: CGPoint(x: w * 0.30, y: h * 0.72))
            path.addLine(to: CGPoint(x: w * 0.48, y: h * 0.58))
            path.addLine(to: CGPoint(x: w * 0.62, y: h * 0.70))
            path.addLine(to: CGPoint(x: w * 0.80, y: h * 0.62))
            path.addLine(to: CGPoint(x: w, y: h * 0.74))
            path.addLine(to: CGPoint(x: w, y: h))
            path.addLine(to: CGPoint(x: 0, y: h))
            path.closeSubpath()
            return path
        }
    }
}

/// The travel article the previews browse.
struct AuroraArticle: View {
    static let pictureHeight: CGFloat = 180

    var linkHighlighted = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            AuroraPicture()
                .frame(width: MockScreenSize.width, height: Self.pictureHeight)
            VStack(alignment: .leading, spacing: 12) {
                Text(verbatim: "ICELAND GUIDE")
                    .font(.system(size: 13, weight: .semibold))
                    .tracking(1.2)
                    .foregroundStyle(Color(white: 0.45))
                Text(verbatim: "Chasing the northern lights")
                    .font(.system(size: 31, weight: .bold, design: .serif))
                    .foregroundStyle(Color(white: 0.1))
                MockTextLines(widths: [342, 320, 330], height: 10)
                Text(verbatim: "Þingvellir National Park")
                    .font(.system(size: 19, weight: .semibold, design: .serif))
                    .underline()
                    .foregroundStyle(Color(red: 0.12, green: 0.36, blue: 0.7))
                    .padding(.horizontal, 4)
                    .background(RoundedRectangle(cornerRadius: 6).fill(Color.blue.opacity(linkHighlighted ? 0.15 : 0)))
                    .padding(.horizontal, -4)
                MockTextLines(widths: [330, 300, 342, 210, 320, 280], height: 10)
            }
            .padding(.horizontal, 24)
            .padding(.top, 22)
            Spacer(minLength: 0)
        }
        .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .top)
        .background(Color.white)
        // A web page: dark text on white, whatever the system's mode.
        .environment(\.colorScheme, .light)
    }
}

/// A video site, the second tab.
private struct VideoPage: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                onboardingAsset("fav-youtube", size: 30, radius: 6)
                Text(verbatim: "YouTube").font(.system(size: 20, weight: .bold)).tracking(-0.6)
                Spacer()
                Image(systemName: "magnifyingglass").font(.system(size: 18, weight: .medium))
            }
            .foregroundStyle(Color(white: 0.1))
            .padding(.horizontal, 20)
            .padding(.top, 64)
            ZStack {
                AuroraPicture()
                Image(systemName: "play.fill")
                    .font(.system(size: 24, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 60, height: 42)
                    .background(Color.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
            }
            .frame(height: 220)
            Text(verbatim: "Iceland in 4K: a night under the aurora")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(Color(white: 0.1))
                .padding(.horizontal, 20)
            MockTextLines(widths: [220], height: 10).padding(.horizontal, 20)
            LinearGradient(colors: [Color(red: 0.25, green: 0.52, blue: 0.72), Color(red: 0.16, green: 0.30, blue: 0.48)], startPoint: .topLeading, endPoint: .bottomTrailing)
                .frame(height: 220)
            Spacer(minLength: 0)
        }
        .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .top)
        .background(Color.white)
        // A web page: dark text on white, whatever the system's mode.
        .environment(\.colorScheme, .light)
    }
}

/// A code site, the third tab.
private struct CodePage: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 10) {
                onboardingAsset("fav-github", size: 30, radius: 15)
                Text(verbatim: "aurora-forecast").font(.system(size: 20, weight: .semibold))
            }
            .padding(.top, 64)
            MockTextLines(widths: [300, 240], height: 10)
            ForEach(0..<6, id: \.self) { index in
                HStack(spacing: 10) {
                    Image(systemName: index < 2 ? "folder.fill" : "doc.text")
                        .foregroundStyle(Color(red: 0.33, green: 0.55, blue: 0.85))
                    Capsule().fill(Color.primary.opacity(0.12)).frame(width: CGFloat(120 + index * 17 % 90), height: 10)
                    Spacer()
                }
                .frame(height: 30)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 22)
        .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .top)
        .background(Color.white)
        // A web page: dark text on white, whatever the system's mode.
        .environment(\.colorScheme, .light)
    }
}

/// The browser's chrome as `MiniBrowserChrome` lays it out: the address bar
/// over the dock. `swipe` moves the bar the way a swipe on it does, the next
/// page's bar coming in beside it; `overview` turns the dock into the tab
/// switcher's and lets the bar go.
struct BrowserChromeMock: View {
    var domains: [String]
    var swipe: CGFloat = 0
    var overview: CGFloat = 0
    var pageCount: Int = 3
    @Environment(\.colorScheme) private var scheme

    /// The bars move with their pages, a screen and a gap apart, so the
    /// last one is fully gone once the next is in.
    private static let barSpan: CGFloat = MockScreenSize.width + 12
    private static let barWidth: CGFloat = MockScreenSize.width - 32

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(spacing: MiniBrowserChromeMetrics.rowSpacing) {
            ZStack {
                ForEach(Array(domains.enumerated()), id: \.offset) { index, domain in
                    bar(domain, ink: ink)
                        .offset(x: (CGFloat(index) - swipe) * Self.barSpan)
                }
            }
            .frame(height: MiniBrowserChromeMetrics.navBarHeight)
            .opacity(1 - overview)
            .offset(y: overview * 30)
            HStack(spacing: 10) {
                side(ink: ink) {
                    ZStack {
                        PageCountBadge(count: pageCount).opacity(1 - overview)
                        Image(systemName: "archivebox")
                            .font(.system(size: 17, weight: .semibold))
                            .opacity(overview)
                    }
                }
                Spacer(minLength: 0)
                Image(systemName: "plus")
                    .font(.system(size: 19 + overview, weight: .semibold))
                    .foregroundStyle(ink)
                    .frame(width: 92 + 8 * overview, height: 42 + 4 * overview)
                    .floatingGlassCapsule()
                Spacer(minLength: 0)
                side(ink: ink) {
                    ZStack {
                        Image(systemName: "ellipsis").opacity(1 - overview)
                        Image(systemName: "laptopcomputer").opacity(overview)
                    }
                    .font(.system(size: 17, weight: .semibold))
                }
            }
            .padding(.horizontal, 7)
            .offset(y: -MiniBrowserChromeMetrics.overviewDockLift * overview)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 26)
    }

    private func bar(_ domain: String, ink: Color) -> some View {
        HStack(spacing: 2) {
            glyph("chevron.backward", ink: ink)
            Text(verbatim: domain)
                .zenFont(16, weight: .semibold, design: .rounded)
                .foregroundStyle(ink)
                .lineLimit(1)
                .frame(maxWidth: .infinity)
            glyph("arrow.clockwise", ink: ink)
        }
        .padding(.horizontal, 8)
        .frame(width: Self.barWidth, height: MiniBrowserChromeMetrics.navBarHeight)
        .floatingGlassCapsule()
    }

    private func side<Content: View>(ink: Color, @ViewBuilder content: () -> Content) -> some View {
        let side = MiniBrowserChromeMetrics.dockHeight + (MiniBrowserChromeMetrics.overviewDockHeight - MiniBrowserChromeMetrics.dockHeight) * overview
        return content()
            .foregroundStyle(ink)
            .frame(width: side, height: side)
            .floatingGlassCapsule()
    }

    private func glyph(_ name: String, ink: Color) -> some View {
        Image(systemName: name)
            .font(.system(size: 18, weight: .semibold))
            .foregroundStyle(ink)
            .frame(width: 44, height: 44)
    }
}

/// Three open pages, from the page itself to the tab switcher's deck, laid
/// out with the app's own `PageDeckGeometry`. `swipe` is the address bar's
/// swipe from the first page to the second; `deck` the pull up into the tab
/// switcher; `focus` the card the deck rests on.
struct BrowserScene: View {
    var swipe: CGFloat
    var deck: CGFloat
    var focus: CGFloat = 1

    var showsHeaders = true
    /// Which page sits in each place of the deck, back to front.
    var contentOrder = [0, 1, 2]
    /// The address in the bar for each place.
    var domains = ["aurora-guide.com", "youtube.com"]
    /// An empty new tab after the last page, to swipe on to.
    var newPageAfter = false
    /// How far that new tab has joined the deck, 0...1: the cards make room
    /// and it takes the front.
    var newPage: CGFloat = 1
    /// The link on the article under a finger.
    var linkHighlighted = false
    /// The bars step back, for a link preview open over the page.
    var chromeAway = false

    private static let screen = MockScreenSize.screen
    private static let titles = [("Northern lights", "fav-wikipedia"), ("YouTube", "fav-youtube"), ("GitHub", "fav-github")]

    var body: some View {
        let geometry = PageDeckGeometry(screen: Self.screen, count: newPageAfter ? 3 + newPage : 3)
        ZStack(alignment: .topLeading) {
            NebelwaldBackground()
                .frame(width: Self.screen.width, height: Self.screen.height)
            ForEach(0..<(newPageAfter ? 4 : 3), id: \.self) { index in
                let i = CGFloat(index)
                let card = geometry.frame(index: i, focus: focus)
                let pageX = (i - swipe) * (Self.screen.width + 12)
                let scale = 1 + (card.width / Self.screen.width - 1) * deck
                let x = Self.screen.width / 2 + pageX + (card.midX - Self.screen.width / 2 - pageX) * deck
                let y = Self.screen.height / 2 + (card.midY - Self.screen.height / 2) * deck
                if index < 3 {
                    ZStack(alignment: .topLeading) {
                        page(contentOrder[index])
                            .frame(width: Self.screen.width, height: Self.screen.height)
                            .clipShape(RoundedRectangle(cornerRadius: 46 * deck, style: .continuous))
                            .shadow(color: .black.opacity(0.18 * deck), radius: 20)
                            .scaleEffect(scale)
                            .position(x: x, y: y)
                        header(contentOrder[index])
                            .position(x: x - card.width / 2 + 60, y: y - card.height / 2 - 20)
                            // Only the card in front carries its icon and name.
                            .opacity(showsHeaders ? deck * max(0, 1 - abs(i - focus)) : 0)
                    }
                } else {
                    // The new tab: empty, it wears the switcher's fog.
                    NebelwaldBackground()
                        .frame(width: Self.screen.width, height: Self.screen.height)
                        .clipShape(RoundedRectangle(cornerRadius: 46 * deck, style: .continuous))
                        .shadow(color: .black.opacity(0.18 * deck), radius: 20)
                        .scaleEffect(scale * (1 - 0.15 * deck * (1 - newPage)))
                        .position(x: x, y: y)
                        .opacity(1 - deck * (1 - newPage))
                }
            }
            BrowserChromeMock(domains: domains, swipe: swipe, overview: deck)
                .frame(width: Self.screen.width, height: Self.screen.height, alignment: .bottom)
                .opacity(chromeAway ? 0 : 1)
                .scaleEffect(chromeAway ? 0.92 : 1, anchor: .bottom)
        }
        .frame(width: Self.screen.width, height: Self.screen.height)
    }

    @ViewBuilder
    private func page(_ index: Int) -> some View {
        switch index {
        case 0: AuroraArticle(linkHighlighted: linkHighlighted)
        case 1: VideoPage()
        default: CodePage()
        }
    }

    private func header(_ index: Int) -> some View {
        HStack(spacing: 6) {
            onboardingAsset(Self.titles[index].1, size: 18, radius: 5)
            Text(verbatim: Self.titles[index].0)
                .font(.system(size: 13, weight: .semibold, design: .rounded))
                .lineLimit(1)
        }
        .frame(width: 120, alignment: .leading)
    }
}

/// Long-press a link: the finger rests on it, the page dims, and the preview
/// card grows out of the link with its glass buttons under it. Then the
/// finger scrolls the page inside the card, which works like any page.
/// Drawn over the browser, which hides its own bars meanwhile.
struct PeekOverlay: View {
    /// 0 page, 1 finger down, 2 card open, 3 finger on the card, 4 scrolled.
    let step: Int

    var body: some View {
        ZStack {
            Color.black.opacity(step >= 2 ? 0.28 : 0)
            card
                .scaleEffect(step >= 2 ? 1 : 0.1, anchor: UnitPoint(x: 0.3, y: 0.66))
                .opacity(step >= 2 ? 1 : 0)
            MockFingertip()
                .position(x: step >= 3 ? 220 : 130, y: step == 4 ? 210 : (step == 3 ? 390 : 410))
                .opacity(step == 1 || step == 3 || step == 4 ? 1 : 0)
                .scaleEffect(step == 1 || step >= 3 ? 1 : 1.4)
        }
        .frame(width: MockScreenSize.width, height: MockScreenSize.height)
    }

    /// The preview card as `SpacePeekCard` draws it: the page, rounded, with
    /// the three round glass buttons at the trailing edge under it.
    private var card: some View {
        VStack(spacing: 14) {
            VStack(alignment: .leading, spacing: 12) {
                AuroraPicture()
                    .frame(width: 350, height: 170)
                Text(verbatim: "Þingvellir National Park")
                    .font(.system(size: 26, weight: .bold, design: .serif))
                    .foregroundStyle(Color(white: 0.1))
                    .padding(.horizontal, 20)
                Text(verbatim: "45 minutes from Reykjavík")
                    .font(.system(size: 15))
                    .foregroundStyle(Color(white: 0.4))
                    .padding(.horizontal, 20)
                MockTextLines(widths: [290, 270, 300, 180], height: 9)
                    .padding(.horizontal, 20)
                Text(verbatim: "Best time to go")
                    .font(.system(size: 20, weight: .bold, design: .serif))
                    .foregroundStyle(Color(white: 0.1))
                    .padding(.horizontal, 20)
                    .padding(.top, 6)
                MockTextLines(widths: [300, 260, 290, 300, 220, 280, 240], height: 9)
                    .padding(.horizontal, 20)
            }
            .offset(y: step == 4 ? -200 : 0)
            .frame(width: 350, height: 450, alignment: .top)
            .background(Color.white)
        // A web page: dark text on white, whatever the system's mode.
        .environment(\.colorScheme, .light)
            .clipShape(RoundedRectangle(cornerRadius: 32, style: .continuous))
            .shadow(color: .black.opacity(0.35), radius: 30, y: 12)
            HStack(spacing: 12) {
                Spacer(minLength: 0)
                round("ellipsis")
                round("arrow.up.left.and.arrow.down.right")
                round("xmark")
            }
            .frame(width: 350)
        }
        .offset(y: -20)
    }

    private func round(_ name: String) -> some View {
        Image(systemName: name)
            .font(.system(size: 18, weight: .semibold))
            .foregroundStyle(.black)
            .frame(width: MiniBrowserChromeMetrics.dockHeight, height: MiniBrowserChromeMetrics.dockHeight)
            .floatingGlassCapsule()
    }
}

/// The bookmarks wait behind the tab switcher: swipe on past the last card
/// and the browser moves aside as a darker card; a folder opens into its own
/// card.
struct BookmarksDrawerPage: View {
    var folderOpen: Bool
    @Environment(\.colorScheme) private var scheme

    static let travel: CGFloat = MockScreenSize.width * DrawerMotion.widthShare
    /// Where the "Iceland trip" folder row sits once the drawer is open.
    static let folderPoint = CGPoint(x: MockScreenSize.width - travel + 110, y: 136)

    var body: some View { bookmarksPage }

    private var bookmarksPage: some View {
        let ink = Palette.ink(scheme)
        return VStack(alignment: .leading, spacing: 0) {
            Text(verbatim: "Bookmarks")
                .font(.system(size: 30, weight: .bold, design: .rounded))
                .padding(.horizontal, 24)
                .padding(.top, 70)
                .padding(.bottom, 14)
            VStack(alignment: .leading, spacing: 0) {
                folderRow("Iceland trip", open: folderOpen)
                // Unfolds like an accordion: the rows are always there, the
                // folder's height opens over them and the rows below move down.
                VStack(alignment: .leading, spacing: 0) {
                    row(icon: "fav-wikipedia", "Chasing the northern lights")
                    row(icon: "fav-googledocs", "Ring Road packing list")
                    row(icon: "fav-youtube", "Iceland in 4K")
                }
                .padding(.leading, BookmarksPageView.levelIndent)
                .opacity(folderOpen ? 1 : 0)
                .frame(height: folderOpen ? nil : 0, alignment: .top)
                .clipped()
            }
            .padding(.bottom, folderOpen ? BookmarksPageView.cardBottom : 0)
            .background {
                if folderOpen {
                    RoundedRectangle(cornerRadius: BookmarksPageView.cardRadius, style: .continuous)
                        .fill(ink.opacity(0.06))
                        .transition(.opacity)
                }
            }
            .padding(.horizontal, BookmarksPageView.sideMargin)
            folderRow("Recipes", open: false).padding(.horizontal, BookmarksPageView.sideMargin)
            row(icon: "fav-wikipedia", "Aurora – Wikipedia").padding(.horizontal, BookmarksPageView.sideMargin)
            row(icon: "fav-github", "GitHub").padding(.horizontal, BookmarksPageView.sideMargin)
            Spacer(minLength: 0)
        }
        .foregroundStyle(ink)
        .padding(.leading, MockScreenSize.width - Self.travel)
        .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .topLeading)
        .background(Nebelwald.base(scheme))
    }

    private func folderRow(_ title: String, open: Bool) -> some View {
        HStack(spacing: 12) {
            Image(systemName: open ? "folder.fill" : "folder")
                .font(.system(size: 18, weight: .medium))
                .frame(width: 24)
            Text(verbatim: title).font(.system(size: 17, weight: .medium))
            Spacer()
            Image(systemName: "chevron.right")
                .font(.system(size: 13, weight: .semibold))
                .rotationEffect(.degrees(open ? 90 : 0))
                .opacity(0.4)
        }
        .padding(.horizontal, BookmarksPageView.rowPadding)
        .frame(height: BookmarksPageView.rowHeight)
    }

    private func row(icon: String, _ title: String) -> some View {
        HStack(spacing: 12) {
            onboardingAsset(icon, size: 22, radius: 5).frame(width: 24)
            Text(verbatim: title).font(.system(size: 17, weight: .medium)).lineLimit(1)
            Spacer()
        }
        .padding(.horizontal, BookmarksPageView.rowPadding)
        .frame(height: BookmarksPageView.rowHeight)
    }
}

/// A quiet stand-in for the system keyboard: the letter rows and the bottom
/// row, keys only, sitting on whatever glass it is put on.
private struct KeyboardMock: View {
    @Environment(\.colorScheme) private var scheme

    private static let rows = ["QWERTYUIOP", "ASDFGHJKL", "ZXCVBNM"]
    private static let gap: CGFloat = 6
    private static let keyHeight: CGFloat = 40

    var body: some View {
        let dark = scheme == .dark
        let keyFill = dark ? Color(white: 0.42) : Color.white
        let sideFill = dark ? Color(white: 0.3) : Color(white: 0.7)
        let label = dark ? Color.white : Color.black
        GeometryReader { geo in
            let unit = (geo.size.width - 16 - Self.gap * 9) / 10
            VStack(spacing: 11) {
                row(Self.rows[0], unit: unit, fill: keyFill, label: label)
                row(Self.rows[1], unit: unit, fill: keyFill, label: label)
                HStack(spacing: Self.gap) {
                    special("shift", width: unit * 1.3, fill: sideFill, label: label)
                    Spacer(minLength: 0)
                    row(Self.rows[2], unit: unit, fill: keyFill, label: label)
                    Spacer(minLength: 0)
                    special("delete.left", width: unit * 1.3, fill: sideFill, label: label)
                }
                HStack(spacing: Self.gap) {
                    key(width: unit * 2.4, fill: sideFill) {
                        Text(verbatim: "123").font(.system(size: 15, weight: .regular))
                    }
                    .foregroundStyle(label)
                    key(width: nil, fill: keyFill) {
                        Text(verbatim: "space").font(.system(size: 15, weight: .regular))
                    }
                    .foregroundStyle(label)
                    key(width: unit * 2.4, fill: Color.accentColor) {
                        Text(verbatim: "go").font(.system(size: 15, weight: .semibold))
                    }
                    .foregroundStyle(.white)
                }
            }
            .padding(8)
        }
        .frame(height: Self.keyHeight * 4 + 11 * 3 + 16)
    }

    private func row(_ letters: String, unit: CGFloat, fill: Color, label: Color) -> some View {
        HStack(spacing: Self.gap) {
            ForEach(Array(letters), id: \.self) { letter in
                key(width: unit, fill: fill) {
                    Text(verbatim: String(letter)).font(.system(size: 20, weight: .regular))
                }
                .foregroundStyle(label)
            }
        }
    }

    private func special(_ symbol: String, width: CGFloat, fill: Color, label: Color) -> some View {
        key(width: width, fill: fill) {
            Image(systemName: symbol).font(.system(size: 16, weight: .regular))
        }
        .foregroundStyle(label)
    }

    private func key<Label: View>(width: CGFloat?, fill: Color, @ViewBuilder label: () -> Label) -> some View {
        label()
            .frame(width: width, height: Self.keyHeight)
            .frame(maxWidth: width == nil ? .infinity : nil)
            .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(fill))
            .shadow(color: .black.opacity(0.12), radius: 0, y: 1)
    }
}

struct MockTextLines: View {
    var widths: [CGFloat]
    var height: CGFloat = 7
    var body: some View {
        VStack(alignment: .leading, spacing: height) {
            ForEach(Array(widths.enumerated()), id: \.offset) { _, width in
                Capsule().fill(Color.primary.opacity(0.09)).frame(width: width, height: height)
            }
        }
    }
}
