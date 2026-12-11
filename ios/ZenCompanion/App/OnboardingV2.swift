import SwiftUI

// PROTOTYPE of the new onboarding (branch t3/onboarding-v2-prototype).
//
// Design rules for these pages: choices are plain Liquid Glass elements, one
// per option or one per group with hairline dividers. No lift fill, no rim,
// no card inside the glass. Content hangs at the bottom of the page: free
// space stays on top. The app's own parts (search sheet, address field,
// essentials grid, suggestion rows) are used wherever the page shows the app.
// Every choice lives in local state only: nothing here is saved yet.

struct OnboardingV2View: View {
    let onFinish: () -> Void

    /// Signed in to the Zen account (the app's session).
    var isSignedIn = false
    /// Opens the app's Mozilla sign-in sheet.
    var onSignIn: (() -> Void)?
    /// Opens the app's sign-in help.
    var onSignInHelp: () -> Void = {}

    init(
        isSignedIn: Bool = false,
        onSignIn: (() -> Void)? = nil,
        onSignInHelp: @escaping () -> Void = {},
        onFinish: @escaping () -> Void
    ) {
        self.isSignedIn = isSignedIn
        self.onSignIn = onSignIn
        self.onSignInHelp = onSignInHelp
        self.onFinish = onFinish
        // The essentials' icons come from the bundle, ready before the first
        // frame: nothing on the welcome page waits for the network.
        SearchLayerMock.seedIcons()
    }

    @Environment(\.colorScheme) private var scheme
    @Environment(\.verticalSizeClass) private var verticalSizeClass

    enum Page: Hashable {
        case welcome, search, privacy, archive, fork, spaces, start, more
    }

    @State private var page: Page = .welcome
    @State private var forward = true
    /// The welcome intro has played: the button and dots may show.
    @State private var welcomeReady = false
    /// PROTOTYPE: bumped by the Replay button to play the welcome again.
    @State private var welcomeReplay = 0
    @State private var usesZen = false
    /// Signed in with the Zen account on the Zen page (not "Later").
    @State private var signedIn = false
    /// Sign-in was opened once: the help link shows from then on.
    @State private var signInTried = false

    @State private var engineID = SearchEngine.duckDuckGo.id
    @State private var blockAds = true
    @State private var cookies: CookieBannerMode = .decline
    @State private var archiveAfter: ArchiveAfter = .month
    @State private var launch: LaunchDestination = .tabs
    @State private var feature: Feature = .peek

    /// The pages in order. The default-browser page is left out on iOS until
    /// Apple grants the entitlement.
    private var path: [Page] {
        [.welcome, .search, .privacy, .archive, .fork]
            + (usesZen ? [.spaces] : [])
            + [.start, .more]
    }

    private var index: Int { path.firstIndex(of: page) ?? 0 }
    private var compact: Bool { verticalSizeClass == .compact }

    /// Pages that talk about Zen carry the disclaimer under their text.
    private var showsDisclaimer: Bool {
        [.fork, .spaces].contains(page)
    }

    var body: some View {
        ZStack {
            OnboardingBackdrop().ignoresSafeArea()
            // Always there, only faded: its own calm fade, slower than the
            // page change, so the deep mesh melts into the lighter fog of
            // the next pages instead of cutting to it.
            WelcomeGradient(flowing: page == .welcome)
                .ignoresSafeArea()
                .opacity(page == .welcome ? 1 : 0)
                .animation(welcomeFade, value: page == .welcome)
            VStack(spacing: 0) {
                topBar
                ZStack {
                    pageView(page)
                        .environment(\.onboardingDisclaimer, showsDisclaimer)
                        // Whatever had the keyboard under the onboarding lets it go.
                        .onAppear {
                            UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
                        }
                        .id(page)
                        .transition(.asymmetric(
                            insertion: .move(edge: forward ? .trailing : .leading).combined(with: .opacity),
                            removal: .move(edge: forward ? .leading : .trailing).combined(with: .opacity)
                        ))
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                Group {
                    if compact { compactBottom } else { bottom }
                }
                // The light button and dots turn into the usual dark ones
                // with the background, not in one frame.
                .animation(welcomeFade, value: page == .welcome)
                .opacity(page != .welcome || welcomeReady ? 1 : 0)
                .offset(y: page != .welcome || welcomeReady ? 0 : 16)
                .animation(welcomeSettle, value: welcomeReady)
            }
            .frame(maxWidth: compact ? .infinity : SpacesLayout.maxWidth)
            .padding(.horizontal, compact ? 12 : 0)
        }
        // The sheet signed in: on to the start page.
        .onChange(of: isSignedIn) { _, signed in
            if signed && page == .spaces {
                signedIn = true
                next()
            }
        }
        .onAppear { OrientationLock.portrait(true) }
        .onDisappear { OrientationLock.portrait(false) }
        // A tap on Continue, Back or Skip, and every choice, is felt.
        .sensoryFeedback(.impact(weight: .light), trigger: page)
        .sensoryFeedback(.selection, trigger: engineID)
        .sensoryFeedback(.selection, trigger: cookies)
        .sensoryFeedback(.selection, trigger: archiveAfter)
        .sensoryFeedback(.selection, trigger: launch)
        .sensoryFeedback(.selection, trigger: feature)
    }

    // MARK: Navigation

    private func go(_ target: Page) {
        forward = (path.firstIndex(of: target) ?? 0) >= index
        withAnimation(.spring(response: 0.45, dampingFraction: 0.9)) { page = target }
    }

    private func next() {
        if index + 1 < path.count { go(path[index + 1]) } else { onFinish() }
    }

    private func back() {
        if index > 0 { go(path[index - 1]) }
    }

    /// On to the next question: the Zen question first, then (past it) the
    /// start page from the Zen pages, and the last page from everywhere else.
    private func skip() {
        if let fork = path.firstIndex(of: .fork), index < fork {
            go(.fork)
        } else if page == .spaces {
            go(.start)
        } else {
            go(.more)
        }
    }

    // MARK: Chrome around the pages

    private var topBar: some View {
        HStack {
            if index > 0 {
                // Plain, like Skip: only the chevron.
                Button(action: back) {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(ink.opacity(0.6))
                        .frame(width: 44, height: 44, alignment: .leading)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityLabel(Text("Back"))
            }
            Spacer(minLength: 8)
            if ![Page.welcome, .fork, .spaces, .more].contains(page) {
                // Just two chevrons: "skip ahead" without the word.
                Button(action: skip) {
                    Image(systemName: "chevron.forward.2")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(ink.opacity(0.6))
                        .frame(width: 44, height: 44, alignment: .trailing)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityLabel(Text("Skip"))
            }
        }
        .padding(.horizontal, 20)
        .frame(height: 52)
        // How far along, at the height of the buttons beside it.
        .overlay {
            dots
                .opacity(page != .welcome || welcomeReady ? 1 : 0)
                .animation(welcomeFade, value: page == .welcome)
                .animation(welcomeSettle, value: welcomeReady)
                .allowsHitTesting(false)
        }
    }

    private var primaryTitle: LocalizedStringKey {
        switch page {
        case .welcome: "Let’s go"
        case .more: "Start browsing"
        case .fork: "Yes, I use Zen"
        case .spaces: isSignedIn ? "Continue" : "Sign in with Mozilla"
        default: "Continue"
        }
    }

    private var secondaryTitle: LocalizedStringKey? {
        switch page {
        case .fork: "I don’t use Zen"
        case .spaces: isSignedIn ? nil : "Later"
        default: nil
        }
    }

    private func primaryAction() {
        if page == .fork {
            usesZen = true
            go(.spaces)
        } else if page == .spaces {
            if isSignedIn {
                signedIn = true
                next()
            } else if let onSignIn {
                signInTried = true
                onSignIn()
            } else {
                // No app around it (previews): play along.
                signedIn = true
                next()
            }
        } else {
            next()
        }
    }

    private func secondaryAction() {
        if page == .fork {
            usesZen = false
            signedIn = false
            go(.start)
        } else if page == .spaces {
            signedIn = false
            next()
        } else {
            next()
        }
    }

    private var bottom: some View {
        VStack(spacing: 0) {
            Color.clear.frame(height: 24)
            PrimaryCapsuleButton(
                titleKey: primaryTitle,
                scheme: scheme,
                fill: page == .welcome ? welcomeInk(scheme) : nil,
                foreground: page == .welcome ? Color(white: 0.16) : nil,
                action: primaryAction
            )
                .padding(.horizontal, 24)
                .padding(.bottom, secondaryTitle == nil ? 12 : 0)
            if let secondaryTitle {
                secondary(secondaryTitle, action: secondaryAction)
            }
            // Only once the sign-in sheet has been open: a way out if it
            // did not work.
            if page == .spaces && signInTried && !isSignedIn {
                Button(action: onSignInHelp) {
                    Text(verbatim: "Need help signing in?")
                        .zenFont(15, design: .rounded)
                        .foregroundStyle(ink.opacity(0.5))
                        .frame(minHeight: 36)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.25), value: signInTried)
    }

    /// Sideways the screen is short: the second choice and the main button
    /// share one row.
    private var compactBottom: some View {
        HStack(spacing: 12) {
            Spacer(minLength: 8)
            if let secondaryTitle {
                Button(action: secondaryAction) {
                    Text(secondaryTitle)
                        .zenFont(17, weight: .semibold, design: .rounded)
                        .foregroundStyle(ink.opacity(0.65))
                        .padding(.horizontal, 12)
                        .frame(minHeight: 48)
                }
                .buttonStyle(PressedButtonStyle())
            }
            PrimaryCapsuleButton(titleKey: primaryTitle, scheme: scheme, action: primaryAction)
                .frame(width: 260)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 8)
    }

    private func secondary(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(ink.opacity(0.65))
                .frame(maxWidth: .infinity, minHeight: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .padding(.horizontal, 24)
        .padding(.top, 6)
    }

    private var dots: some View {
        HStack(spacing: 6) {
            ForEach(Array(path.enumerated()), id: \.offset) { offset, _ in
                Capsule()
                    .fill(dotInk.opacity(offset == index ? 1 : 0.22))
                    .frame(width: offset == index ? 18 : 6, height: 6)
            }
        }
        .animation(.easeInOut(duration: 0.25), value: index)
    }

    private var ink: Color { Palette.ink(scheme) }
    private var dotInk: Color { page == .welcome ? welcomeInk(scheme) : ink }

    // MARK: Pages

    @ViewBuilder
    private func pageView(_ page: Page) -> some View {
        switch page {
        case .welcome:
            WelcomeIntro(animated: forward, replay: welcomeReplay) {
                welcomeReady = true
            }
        case .search:
            PageLayout(
                choicesTitle: "Pick your search engine",
                subtitle: "You can change it any time in Settings, and add your own search engine there too."
            ) {
                SearchEngineCards(selection: $engineID)
            }
        case .privacy:
            PageLayout(
                title: "Fewer ads, no trackers",
                subtitle: "And no more cookie pop-ups. Change it any time, for every site or just one."
            ) {
                AdBlockDemo(blocking: blockAds, cookieBanners: cookies != .off)
            } controls: {
                PrivacyControls(blockAds: $blockAds, cookies: $cookies)
            }
        case .archive:
            PageLayout(
                title: "Tabs tidy up on their own",
                subtitle: "Tabs you haven’t looked at in a while move to the Archive. Nothing gets lost."
            ) {
                ArchiveDemo(after: archiveAfter)
            } controls: {
                ArchiveChoices(selection: $archiveAfter)
            }
        case .fork:
            PageLayout(title: "Do you use Zen on your computer?", subtitle: "Z-Sync can bring your spaces, tabs and bookmarks over, both ways.") {
                ZenDevicesIllustration()
            }
        case .spaces:
            PageLayout(title: "Everything in sync with Zen", subtitle: "Spaces, pinned tabs, essentials and bookmarks, both ways.") {
                ZenSyncPreview()
            }
        case .start:
            PageLayout(title: "Where should Z\u{2011}Sync start?", subtitle: "Choose what you see first when the app starts up.") {
                StartPreview(selection: launch)
            } controls: {
                StartCards(selection: $launch, showsSpaces: usesZen && signedIn)
            }
        case .more:
            PageLayout(title: "More to discover", subtitle: nil) {
                MorePreview(feature: feature)
            } controls: {
                MoreList(selection: $feature)
            }
        }
    }
}

// MARK: - Orientation

/// The onboarding is portrait-only on the iPhone; the app turns again once it
/// is done. The app delegate hands UIKit whatever `mask` says.
@MainActor
enum OrientationLock {
    static var mask: UIInterfaceOrientationMask = .all

    static func portrait(_ on: Bool) {
        guard UIDevice.current.userInterfaceIdiom == .phone else { return }
        mask = on ? .portrait : .all
        for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
            for window in scene.windows {
                window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            }
            if on {
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) { _ in }
            }
        }
    }
}

final class OrientationAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        OrientationLock.mask
    }
}

// MARK: - Page layout

private struct OnboardingDisclaimerKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    /// The page talks about Zen: its text ends with the disclaimer.
    fileprivate var onboardingDisclaimer: Bool {
        get { self[OnboardingDisclaimerKey.self] }
        set { self[OnboardingDisclaimerKey.self] = newValue }
    }
}

/// Everything hangs at the bottom. With a picture: picture, headline,
/// controls. Without one: free space, headline, choices. Sideways, the
/// picture goes left and the text and choices scroll on the right.
private struct PageLayout<Art: View, Controls: View>: View {
    let title: LocalizedStringKey
    let subtitle: LocalizedStringKey?
    let art: Art?
    let controls: Controls?

    @Environment(\.colorScheme) private var scheme
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.onboardingDisclaimer) private var disclaimer

    var body: some View {
        if verticalSizeClass == .compact {
            HStack(spacing: 20) {
                if let art {
                    art.frame(maxWidth: .infinity, maxHeight: .infinity)
                }
                ScrollView {
                    VStack(spacing: 18) {
                        heading
                        if let controls { controls }
                    }
                    .padding(.vertical, 12)
                }
                .scrollBounceBehavior(.basedOnSize)
                .frame(maxWidth: art == nil ? 560 : .infinity)
            }
        } else {
            VStack(spacing: 0) {
                if let art {
                    art.frame(maxWidth: .infinity, maxHeight: .infinity)
                    heading.padding(.top, 36)
                } else {
                    Spacer(minLength: 0)
                    heading
                }
                if let controls { controls.padding(.top, 22) }
            }
        }
    }

    private var heading: some View {
        let ink = Palette.ink(scheme)
        return VStack(alignment: .leading, spacing: 10) {
            Text(title)
                .zenFont(30, weight: .bold, design: .rounded)
                .foregroundStyle(ink)
            if let subtitle {
                Text(subtitle)
                    .zenFont(16, design: .rounded)
                    .foregroundStyle(ink.opacity(0.58))

            }
            if disclaimer {
                Text("Not affiliated with Mozilla or Zen Browser.")
                    .zenFont(14, weight: .medium, design: .rounded)
                    .foregroundStyle(ink.opacity(0.42))
            }
        }
        .multilineTextAlignment(.leading)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 24)
    }
}

extension PageLayout where Controls == EmptyView {
    /// Picture, then headline.
    init(title: LocalizedStringKey, subtitle: LocalizedStringKey?, @ViewBuilder art: () -> Art) {
        self.init(title: title, subtitle: subtitle, art: art(), controls: nil)
    }
}

extension PageLayout where Art == EmptyView {
    /// Headline, then the choices.
    init(choicesTitle title: LocalizedStringKey, subtitle: LocalizedStringKey?, @ViewBuilder controls: () -> Controls) {
        self.init(title: title, subtitle: subtitle, art: nil, controls: controls())
    }
}

extension PageLayout {
    /// Picture, headline, choices.
    init(title: LocalizedStringKey, subtitle: LocalizedStringKey?, @ViewBuilder art: () -> Art, @ViewBuilder controls: () -> Controls) {
        self.init(title: title, subtitle: subtitle, art: art(), controls: controls())
    }
}

// MARK: - Search engine

private struct SearchEngineCards: View {
    @Binding var selection: String

    private static let details: [String: String] = [
        SearchEngine.duckDuckGo.id: "Private and never tracks you",
        SearchEngine.google.id: "The biggest index on the web",
        SearchEngine.ecosia.id: "Plants trees with its profits",
        SearchEngine.brave.id: "Its own independent index",
        SearchEngine.bing.id: "Microsoft’s search engine",
    ]

    var body: some View {
        VStack(spacing: 10) {
            ForEach(SearchEngines.builtIn) { engine in
                GlassChoiceCard(
                    title: engine.displayName,
                    detail: Self.details[engine.id] ?? "",
                    selected: selection == engine.id,
                    action: { selection = engine.id }
                ) {
                    asset("engine-\(engine.id)", size: 34, radius: 9)
                }
            }
        }
        .padding(.horizontal, 20)
    }
}

// MARK: - Ads, trackers, cookie banners

/// Both settings on one glass element: ads and trackers on one switch, a
/// hairline, then the cookie-banner choice.
private struct PrivacyControls: View {
    /// Ads and trackers, together.
    @Binding var blockAds: Bool
    @Binding var cookies: CookieBannerMode
    @Environment(\.colorScheme) private var scheme
    @Namespace private var pill

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(spacing: 0) {
            toggleRow("Block ads and trackers", isOn: $blockAds)
            divider
            VStack(alignment: .leading, spacing: 10) {
                Text(verbatim: "Cookie banners")
                    .zenFont(17, weight: .semibold, design: .rounded)
                    .foregroundStyle(ink)
                    .padding(.horizontal, 6)
                HStack(spacing: 0) {
                    ForEach([CookieBannerMode.off, .decline, .accept], id: \.self) { mode in
                        Button {
                            withAnimation(.spring(response: 0.35, dampingFraction: 0.82)) { cookies = mode }
                        } label: {
                            Text(verbatim: title(mode))
                                .zenFont(16, weight: .semibold, design: .rounded)
                                .foregroundStyle(cookies == mode ? Palette.onInk(scheme) : ink)
                                .frame(maxWidth: .infinity, minHeight: 40)
                                .background {
                                    if cookies == mode {
                                        Capsule().fill(ink).matchedGeometryEffect(id: "pill", in: pill)
                                    }
                                }
                                .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                // A rail under all three, the picked one riding on it.
                .padding(4)
                .background(Capsule().fill(ink.opacity(scheme == .dark ? 0.12 : 0.07)))
            }
            .padding(.horizontal, 12)
            .padding(.top, 14)
            .padding(.bottom, 12)
        }
        .onboardingGlass(cardShape)
        .padding(.horizontal, 20)
    }

    private var divider: some View {
        Rectangle().fill(Palette.ink(scheme).opacity(0.08)).frame(height: 1).padding(.horizontal, 18)
    }

    private func toggleRow(_ title: String, isOn: Binding<Bool>) -> some View {
        Toggle(isOn: isOn) {
            Text(verbatim: title).zenFont(17, weight: .semibold, design: .rounded)
        }
        .foregroundStyle(Palette.ink(scheme))
        .padding(.horizontal, 18)
        .frame(height: 54)
    }

    private func title(_ mode: CookieBannerMode) -> String {
        switch mode {
        case .off: "Off"
        case .decline: "Decline"
        case .accept: "Accept"
        }
    }
}

// MARK: - Archive

/// The onboarding's own list of archive times. "3 days" is being added to
/// the real setting in its own piece of work; until then this enum stands in.
enum ArchiveAfter: CaseIterable, Hashable {
    case hours12, hours24, days3, week, month, never

    var hours: Double? {
        switch self {
        case .hours12: 12
        case .hours24: 24
        case .days3: 24 * 3
        case .week: 24 * 7
        case .month: 24 * 30
        case .never: nil
        }
    }

    var title: String {
        switch self {
        case .hours12: "12 hours"
        case .hours24: "24 hours"
        case .days3: "3 days"
        case .week: "1 week"
        case .month: "1 month"
        case .never: "Never"
        }
    }
}

/// Open tabs and the Archive as two glass panes. Picking a time moves every
/// older tab down into the Archive; "Never" brings them back.
private struct ArchiveDemo: View {
    let after: ArchiveAfter
    @Environment(\.colorScheme) private var scheme
    @Namespace private var space

    private struct Tab: Identifiable {
        let id: String
        let icon: String
        let title: String
        let age: String
        let hours: Double
    }

    private let tabs = [
        Tab(id: "a", icon: "fav-wikipedia", title: "Aurora", age: "Now", hours: 0),
        Tab(id: "b", icon: "fav-googledocs", title: "Packing list", age: "13 hours", hours: 13),
        Tab(id: "c", icon: "fav-youtube", title: "Bike repair", age: "3 days", hours: 72),
        Tab(id: "d", icon: "fav-nytimes", title: "Best films", age: "2 weeks", hours: 336),
        Tab(id: "e", icon: "fav-reddit", title: "Headphones", age: "6 weeks", hours: 1008),
    ]

    private func archived(_ tab: Tab) -> Bool {
        guard let limit = after.hours else { return false }
        return tab.hours > limit
    }

    /// The panes' height at full size: both headers, five rows and the
    /// empty line. Only the height scales them down; the width then grows
    /// back so they stand as wide as the ads demo.
    private static let designHeight: CGFloat = 322
    private static let rowHeight: CGFloat = 36

    var body: some View {
        GeometryReader { geo in
            // A little under full size, so the page breathes.
            let scale = min(0.88, geo.size.height / Self.designHeight)
            let width = min(geo.size.width - 40, demoWidth - 20) / scale
            VStack(spacing: 12) {
                pane("Open tabs", symbol: "square.on.square", rows: tabs.filter { !archived($0) })
                pane("Archive", symbol: "archivebox", rows: tabs.filter(archived))
            }
            .frame(width: width, height: Self.designHeight)
            .scaleEffect(scale)
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .animation(.spring(response: 0.5, dampingFraction: 0.85), value: after)
    }

    private func pane(_ title: String, symbol: String, rows: [Tab]) -> some View {
        let ink = Palette.ink(scheme)
        return VStack(alignment: .leading, spacing: 0) {
            Label(title, systemImage: symbol)
                .font(.system(size: 16, weight: .bold, design: .rounded))
                .foregroundStyle(ink.opacity(0.45))
                .padding(.bottom, 8)
            if rows.isEmpty {
                Text(verbatim: "Nothing here yet")
                    .font(.system(size: 17, weight: .medium, design: .rounded))
                    .foregroundStyle(ink.opacity(0.35))
                    .frame(height: 32)
            }
            ForEach(rows) { tab in
                HStack(spacing: 12) {
                    asset(tab.icon, size: 26, radius: 7)
                    Text(verbatim: tab.title)
                        .font(.system(size: 18, weight: .semibold, design: .rounded))
                        .lineLimit(1)
                    Spacer(minLength: 8)
                    Text(verbatim: tab.age)
                        .font(.system(size: 15, weight: .medium, design: .rounded))
                        .foregroundStyle(ink.opacity(0.45))
                }
                .foregroundStyle(ink)
                .frame(height: Self.rowHeight)
                .matchedGeometryEffect(id: tab.id, in: space)
            }
        }
        .padding(.horizontal, 18)
        .padding(.top, 12)
        .padding(.bottom, 14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .onboardingGlass(RoundedRectangle(cornerRadius: 26, style: .continuous))
    }
}

/// All six choices as glass pills in two rows of three, the picked one
/// solid.
private struct ArchiveChoices: View {
    @Binding var selection: ArchiveAfter
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let ink = Palette.ink(scheme)
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 10), count: 3), spacing: 10) {
            ForEach(ArchiveAfter.allCases, id: \.self) { option in
                let on = selection == option
                Button { selection = option } label: {
                    Text(verbatim: option.title)
                        .zenFont(17, weight: .semibold, design: .rounded)
                        .foregroundStyle(on ? Palette.onInk(scheme) : ink)
                        .lineLimit(1)
                        .minimumScaleFactor(0.85)
                        .frame(maxWidth: .infinity, minHeight: 52)
                        .background { if on { Capsule().fill(ink) } }
                        .contentShape(Capsule())
                        .onboardingGlass(Capsule(), interactive: true)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 20)
        .animation(.easeInOut(duration: 0.2), value: selection)
    }
}

// MARK: - Start page

private struct StartCards: View {
    @Binding var selection: LaunchDestination
    /// Zen Spaces is a choice only once the Zen account is signed in.
    let showsSpaces: Bool
    @Environment(\.colorScheme) private var scheme

    /// With Zen Spaces there are four choices: they scroll in the room of
    /// three (and a peek), so the picture above keeps its size.
    private static let roomForThree: CGFloat = 3 * 68 + 2 * 10 + 40

    var body: some View {
        if showsSpaces {
            ScrollView(.vertical) {
                cards.padding(.vertical, 12)
            }
            .scrollIndicators(.hidden)
            .frame(height: Self.roomForThree + 24)
            .padding(.vertical, -12)
            .mask {
                VStack(spacing: 0) {
                    LinearGradient(colors: [.clear, .black], startPoint: .top, endPoint: .bottom).frame(height: 12)
                    Color.black
                    LinearGradient(colors: [.black, .clear], startPoint: .top, endPoint: .bottom).frame(height: 10)
                }
            }
        } else {
            cards
        }
    }

    private var cards: some View {
        let ink = Palette.ink(scheme)
        return VStack(spacing: 10) {
            ForEach(LaunchDestination.allCases.filter { showsSpaces || $0 != .spaces }) { destination in
                GlassChoiceCard(
                    title: title(destination),
                    detail: detail(destination),
                    selected: selection == destination,
                    action: { selection = destination }
                ) {
                    if destination == .tabs {
                        AppSwitcherGlyph(tint: ink)
                    } else {
                        Image(systemName: symbol(destination))
                            .font(.system(size: 20, weight: .semibold))
                            .foregroundStyle(ink.opacity(0.75))
                    }
                }
            }
        }
        .padding(.horizontal, 20)
        .onAppear {
            if !showsSpaces && selection == .spaces { selection = .tabs }
        }
        .onChange(of: showsSpaces) { _, shows in
            if !shows && selection == .spaces { selection = .tabs }
        }
    }

    private func symbol(_ destination: LaunchDestination) -> String {
        switch destination {
        case .search: "magnifyingglass"
        case .tabs: "square.grid.2x2"
        case .lastTab: "clock.arrow.circlepath"
        case .spaces: "laptopcomputer"
        }
    }

    private func title(_ destination: LaunchDestination) -> String {
        switch destination {
        case .search: "New search"
        case .tabs: "Tab switcher"
        case .lastTab: "Last tab"
        case .spaces: "Zen Spaces"
        }
    }

    private func detail(_ destination: LaunchDestination) -> String {
        switch destination {
        case .search: "Start typing right away"
        case .tabs: "All your open tabs at a glance"
        case .lastTab: "Pick up where you left off"
        case .spaces: "Your spaces from Zen"
        }
    }
}

/// One screen for all the start choices, moving between them the way the
/// app does, one step at a time: the bar swipes on to an empty new tab (or,
/// in the tab switcher, the plus adds one to the front of the deck and it
/// opens) and the search comes up on it; the page shrinks into the tab switcher's deck;
/// the newest card, in front, grows back into its page; the deck slides
/// aside for the Zen spaces drawer.
private struct StartPreview: View {
    let selection: LaunchDestination
    @Environment(\.colorScheme) private var scheme
    /// How far the empty new tab has joined the tab switcher's deck.
    @State private var newPage: CGFloat = 0
    @State private var searchOpen = false
    @State private var deck: CGFloat = 0
    @State private var drawer: CGFloat = 0
    /// 2 is the newest page; 3 the empty new tab after it.
    @State private var swipe: CGFloat = 2

    private static let step = Animation.spring(response: 0.5, dampingFraction: 0.88)
    private static let shrink = Animation.spring(response: 0.6, dampingFraction: 0.88)
    private static let slide = Animation.spring(response: 0.6, dampingFraction: 0.92)

    var body: some View {
        PreviewScreen {
            ZStack(alignment: .topLeading) {
                SpacesDrawerPage()
                ZStack(alignment: .bottom) {
                    // The newest tab is the last one, in front of the deck.
                    BrowserScene(
                        swipe: swipe, deck: deck, focus: 2 + newPage, showsHeaders: true,
                        contentOrder: [2, 1, 0],
                        domains: ["github.com", "youtube.com", "aurora-guide.com", ""],
                        newPageAfter: true,
                        newPage: newPage
                    )
                    Color.black.opacity(searchOpen ? 0.06 : 0)
                    SearchLayerMock(essentials: SearchLayerMock.coolSites, text: "", rows: [], keyboard: true)
                        .frame(width: PreviewSize.width - 16)
                        .padding(.bottom, 8)
                        .offset(y: searchOpen ? 0 : PreviewSize.height)
                }
                .frame(width: PreviewSize.width, height: PreviewSize.height)
                .overlay(Color.black.opacity(0.47 * drawer))
                .clipShape(RoundedRectangle(cornerRadius: 54 * min(1, drawer * 8), style: .continuous))
                .shadow(color: .black.opacity(0.18 * drawer), radius: 18, x: 4)
                .offset(x: -SpacesDrawerPage.travel * drawer)
            }
            .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .topLeading)
        }
        .onAppear {
            swipe = selection == .search ? 3 : 2
            newPage = selection == .search ? 1 : 0
            searchOpen = selection == .search
            deck = Self.showsDeck(selection) ? 1 : 0
            drawer = selection == .spaces ? 1 : 0
        }
        .task(id: selection) {
            let wantsSearch = selection == .search
            let wantsDeck = Self.showsDeck(selection)
            let wantsDrawer = selection == .spaces
            // Undo what is in the way first, in the reverse order it came.
            if searchOpen && !wantsSearch {
                withAnimation(Self.step) { searchOpen = false }
                try? await Task.sleep(for: .seconds(0.28))
            }
            if swipe > 2.5 && !wantsSearch {
                if wantsDeck {
                    // The new tab shrinks into the deck, then leaves it.
                    withAnimation(Self.shrink) { deck = 1 }
                    try? await Task.sleep(for: .seconds(0.45))
                    withAnimation(Self.shrink) { newPage = 0 }
                    try? await Task.sleep(for: .seconds(0.35))
                    swipe = 2
                } else {
                    // The bar swipes back to the page before.
                    withAnimation(Self.slide) { swipe = 2 }
                    try? await Task.sleep(for: .seconds(0.4))
                    newPage = 0
                }
            }
            if drawer > 0.5 && !wantsDrawer {
                withAnimation(Self.shrink) { drawer = 0 }
                try? await Task.sleep(for: .seconds(0.35))
            }
            if Task.isCancelled { return }
            if wantsSearch {
                if swipe < 2.5 {
                    if deck > 0.5 {
                        // In the tab switcher: the plus adds an empty tab
                        // to the front of the deck, and it opens.
                        withAnimation(Self.shrink) { newPage = 1 }
                        try? await Task.sleep(for: .seconds(0.5))
                        if Task.isCancelled { return }
                        swipe = 3
                        withAnimation(Self.shrink) { deck = 0 }
                    } else {
                        // On a page: swipe the bar on to an empty new tab.
                        newPage = 1
                        withAnimation(Self.slide) { swipe = 3 }
                    }
                    try? await Task.sleep(for: .seconds(0.45))
                }
                if Task.isCancelled { return }
                if !searchOpen {
                    withAnimation(Self.step) { searchOpen = true }
                }
                return
            }
            if (deck > 0.5) != wantsDeck {
                withAnimation(Self.shrink) { deck = wantsDeck ? 1 : 0 }
                if wantsDrawer { try? await Task.sleep(for: .seconds(0.45)) }
            }
            if Task.isCancelled { return }
            if wantsDrawer && drawer < 0.5 {
                withAnimation(Self.shrink) { drawer = 1 }
            }
        }
    }

    /// The tab switcher, and Zen Spaces, whose drawer opens beside it.
    private static func showsDeck(_ destination: LaunchDestination) -> Bool {
        destination == .tabs || destination == .spaces
    }

}

/// The spaces drawer as in the app, under a browser moved aside: a Zen
/// space on its own gradient, essentials on top, then the space's name and
/// its pinned tabs; the other spaces as dots.
private struct SpacesDrawerPage: View {
    /// A tab just pinned, at the end of the list.
    var showsNewTab = false
    @Environment(\.colorScheme) private var scheme

    static let travel: CGFloat = PreviewSize.width * DrawerMotion.widthShare
    private static let theme = zenPictureTheme

    var body: some View {
        let ink = Palette.ink(scheme)
        let column = (Self.travel - 40) / 2
        ZStack(alignment: .topLeading) {
            ZenSpaceGradientBackground(theme: Self.theme, scheme: scheme, darkenDots: false)
            SidebarSpace(showsNewTab: showsNewTab)
                .frame(width: column, alignment: .topLeading)
                .scaleEffect(2, anchor: .topLeading)
                .padding(.leading, PreviewSize.width - Self.travel + 20)
                .padding(.top, 64)
            HStack(spacing: 8) {
                Circle().fill(ink).frame(width: 7, height: 7)
                Circle().fill(ink.opacity(0.25)).frame(width: 7, height: 7)
                Circle().fill(ink.opacity(0.25)).frame(width: 7, height: 7)
            }
            .frame(width: Self.travel)
            .padding(.leading, PreviewSize.width - Self.travel)
            .frame(maxHeight: .infinity, alignment: .bottom)
            .padding(.bottom, 40)
        }
        .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .topLeading)
    }
}

/// The one Zen page: the tab switcher slides aside for the spaces drawer, a
/// tab gets pinned into the space, and it all goes back.
private struct ZenSyncPreview: View {
    @State private var drawer: CGFloat = 0
    @State private var pinned = false

    private static let travel = SpacesDrawerPage.travel

    var body: some View {
        PreviewScreen {
            ZStack(alignment: .topLeading) {
                SpacesDrawerPage(showsNewTab: pinned)
                BrowserScene(
                    swipe: 2, deck: 1, focus: 2, showsHeaders: true,
                    contentOrder: [2, 1, 0],
                    domains: ["github.com", "youtube.com", "aurora-guide.com"]
                )
                .frame(width: PreviewSize.width, height: PreviewSize.height)
                .overlay(Color.black.opacity(0.47 * drawer))
                .clipShape(RoundedRectangle(cornerRadius: 54 * min(1, drawer * 8), style: .continuous))
                .shadow(color: .black.opacity(0.18 * drawer), radius: 18, x: 4)
                .offset(x: -Self.travel * drawer)
            }
            .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .topLeading)
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1.0))
                withAnimation(.spring(response: 0.6, dampingFraction: 0.9)) { drawer = 1 }
                try? await Task.sleep(for: .seconds(1.1))
                withAnimation(.spring(response: 0.45, dampingFraction: 0.8)) { pinned = true }
                try? await Task.sleep(for: .seconds(2.6))
                withAnimation(.spring(response: 0.6, dampingFraction: 0.9)) { drawer = 0 }
                try? await Task.sleep(for: .seconds(0.5))
                pinned = false
            }
        }
    }
}

/// The settings' tab-layout picture of the app-switcher deck, without its
/// frame: three cards fanned to the right.
private struct AppSwitcherGlyph: View {
    let tint: Color

    var body: some View {
        ZStack {
            card(tint.opacity(0.3)).scaleEffect(0.82).offset(x: -7)
            card(tint.opacity(0.55)).scaleEffect(0.91).offset(x: -3)
            card(tint).offset(x: 3)
        }
        .frame(width: 30, height: 30)
    }

    private func card(_ fill: Color) -> some View {
        RoundedRectangle(cornerRadius: 3, style: .continuous)
            .fill(fill)
            .frame(width: 14, height: 24)
    }
}

// MARK: - More to discover

enum Feature: String, CaseIterable, Identifiable {
    case peek, bookmarks, essentials, gestures
    var id: String { rawValue }

    var title: String {
        switch self {
        case .peek: "Link previews"
        case .bookmarks: "Bookmarks"
        case .essentials: "Essentials"
        case .gestures: "Familiar gestures"
        }
    }

    var hint: String {
        switch self {
        case .peek: "Long-press a link"
        case .bookmarks: "In the side drawer"
        case .essentials: "Top sites, one tap away"
        case .gestures: "Swipe the bar"
        }
    }
}

private struct MorePreview: View {
    let feature: Feature

    var body: some View {
        Group {
            switch feature {
            case .peek: PeekPreview()
            case .bookmarks: BookmarksPreview()
            case .essentials: EssentialsPreview()
            case .gestures: GesturesPreview()
            }
        }
        .id(feature)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
        .transition(.asymmetric(insertion: .scale(scale: 0.92).combined(with: .opacity), removal: .opacity))
    }
}

/// One glass element per feature; the one being shown turns solid.
private struct MoreList: View {
    @Binding var selection: Feature
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(spacing: 6) {
            ForEach(Feature.allCases) { feature in
                let on = selection == feature
                Button {
                    withAnimation(.spring(response: 0.4, dampingFraction: 0.85)) { selection = feature }
                } label: {
                    HStack {
                        Text(verbatim: feature.title).zenFont(17, weight: .semibold, design: .rounded)
                        Spacer(minLength: 8)
                        Text(verbatim: feature.hint).zenFont(13, design: .rounded).opacity(0.65)
                    }
                    .foregroundStyle(on ? Palette.onInk(scheme) : ink)
                    .padding(.horizontal, 20)
                    .frame(maxWidth: .infinity, minHeight: 46)
                    .background { if on { Capsule().fill(ink) } }
                    .contentShape(Capsule())
                    .onboardingGlass(Capsule(), interactive: true)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 20)
    }
}

// MARK: - The search layer, as the app shows it

/// The browser's search layer, made of its own parts: the essentials grid,
/// the suggestion rows, the native field and the close circle. On the
/// onboarding it is one rounded glass sheet with room under the field.
private struct SearchLayerMock: View {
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

// MARK: - Welcome

/// The first page's own background: the tab switcher's Nebelwald, the same
/// greens and grain, deeper and with gray mist, but as a mesh that keeps flowing, stronger than on
/// the other pages.
private struct WelcomeGradient: View {
    /// Off once it has faded out, so it does not draw every frame unseen.
    var flowing = true
    @Environment(\.colorScheme) private var scheme
    @Environment(\.displayScale) private var displayScale

    private static let sage = Color(red: 0xA9 / 255, green: 0xC9 / 255, blue: 0xB8 / 255)
    private static let deep = Color(red: 28 / 255, green: 48 / 255, blue: 38 / 255)
    private static let moss = Color(red: 0x3A / 255, green: 0x58 / 255, blue: 0x4A / 255)
    private static let sageDeep = Color(red: 0x5E / 255, green: 0x80 / 255, blue: 0x6E / 255)
    private static let fogDeep = Color(red: 0x7C / 255, green: 0x9C / 255, blue: 0x8A / 255)
    /// A lighter gray-green in place of the sand of the other pages.
    private static let mist = Color(red: 0x8E / 255, green: 0x9A / 255, blue: 0x95 / 255)

    private var colors: [Color] {
        let fog = Nebelwald.fog
        if scheme == .dark {
            let base = Nebelwald.baseDark
            let dim = fog.opacity(0.55)
            return [
                base, Self.deep, base,
                Self.deep, Nebelwald.accent.opacity(0.8), Self.deep,
                dim, base, Self.deep,
                base, Self.deep, dim,
            ]
        }
        // Deeper than the other pages, so the light mark, title and button
        // read on it; darkest at the bottom, where the text sits.
        return [
            Self.fogDeep, Self.sageDeep, Self.fogDeep,
            Self.sageDeep, Self.fogDeep, Self.moss,
            Self.mist, Self.sageDeep, Self.moss,
            Self.moss, Self.mist, Self.sageDeep,
        ]
    }

    var body: some View {
        ZStack {
            scheme == .dark ? Nebelwald.base(scheme) : Self.sageDeep
            TimelineView(.animation(minimumInterval: nil, paused: !flowing)) { timeline in
                let t = timeline.date.timeIntervalSinceReferenceDate
                if #available(iOS 18.0, *) {
                    MeshGradient(width: 3, height: 4, points: Self.points(t), colors: colors)
                } else {
                    fallback(t)
                }
            }
            if let tile = scheme == .dark ? Nebelwald.darkGrain : Nebelwald.lightGrain {
                Image(decorative: tile, scale: displayScale)
                    .resizable(resizingMode: .tile)
                    .opacity(scheme == .dark ? 0.03 : 0.06)
                    .blendMode(scheme == .dark ? .screen : .multiply)
            }
        }
        .allowsHitTesting(false)
    }

    /// The inner points wander slowly; the edges stay on the edges.
    private static func points(_ t: Double) -> [SIMD2<Float>] {
        func w(_ speed: Double, _ phase: Double, _ amount: Double) -> Float {
            Float(sin(t * speed + phase) * amount)
        }
        return [
            [0, 0], [0.5 + w(0.25, 0, 0.22), 0], [1, 0],
            [0, 0.33 + w(0.3, 1, 0.1)], [0.5 + w(0.28, 2, 0.2), 0.35 + w(0.35, 3, 0.12)], [1, 0.3 + w(0.25, 4, 0.1)],
            [0, 0.68 + w(0.3, 5, 0.1)], [0.45 + w(0.33, 6, 0.22), 0.66 + w(0.25, 7, 0.1)], [1, 0.7 + w(0.35, 8, 0.1)],
            [0, 1], [0.55 + w(0.25, 9, 0.22), 1], [1, 1],
        ]
    }

    private func fallback(_ t: Double) -> some View {
        ZStack {
            Circle().fill(Self.sage).frame(width: 420)
                .offset(x: CGFloat(sin(t * 0.3) * 80), y: -160)
            Circle().fill(Nebelwald.fog.opacity(0.6)).frame(width: 380)
                .offset(x: CGFloat(cos(t * 0.25) * 90) + 60, y: 60)
            Circle().fill(Self.mist).frame(width: 320)
                .offset(x: -90, y: CGFloat(sin(t * 0.35) * 60) + 240)
        }
        .blur(radius: 80)
        .opacity(scheme == .dark ? 0.3 : 0.8)
    }
}

/// The one color of the welcome: the mark's glass, the title, the dots and
/// the button are all this light, warm sage white, over the darker welcome fog.
func welcomeInk(_ scheme: ColorScheme) -> Color {
    Color(red: 0.92, green: 0.94, blue: 0.88)
}

/// How the welcome comes to rest: the title, dots and button come in
/// together once the mark is drawn.
let welcomeSettle = Animation.spring(duration: 0.9, bounce: 0.25)

/// How the welcome's deep background and light chrome fade into the next
/// pages, and back.
let welcomeFade = Animation.easeInOut(duration: 0.8)

/// The welcome: the two rings of the Z-Sync mark draw themselves in white
/// Liquid Glass, both at once, one each way round. Then the title, dots and button come
/// in together. Coming back to the page skips straight to the end. A tap on
/// the mark draws it again.
private struct WelcomeIntro: View {
    let animated: Bool
    let replay: Int
    let onReady: () -> Void

    @State private var draw: CGFloat = 0
    @State private var settled = false
    @State private var replays = 0
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        GeometryReader { geo in
            let h = geo.size.height
            let markSize = min(290, h * 0.52, geo.size.width * 0.72)
            ZStack {
                DrawnMark(progress: draw)
                    .frame(width: markSize, height: markSize)
                    .contentShape(Rectangle())
                    .onTapGesture { replays += 1 }
                    .position(x: geo.size.width / 2, y: h * 0.42)
                Text("Welcome to Z\u{2011}Sync")
                    .zenFont(36, weight: .bold, design: .rounded)
                    .foregroundStyle(welcomeInk(scheme))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 24)
                    .opacity(settled ? 1 : 0)
                    .offset(y: settled ? 0 : 16)
                    .position(x: geo.size.width / 2, y: h - 60)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text("Welcome to Z\u{2011}Sync"))
        .accessibilityAddTraits(.isHeader)
        .task(id: replay * 1000 + replays) {
            if replay == 0 && replays == 0 && !animated {
                draw = 1
                settled = true
                onReady()
                return
            }
            // The Replay button plays it all again; a tap on the mark only
            // redraws the mark.
            let withTitle = replays == 0
            draw = 0
            if withTitle { settled = false }
            try? await Task.sleep(for: .seconds(0.3))
            await run(duration: 1.6) { draw = $0 }
            guard withTitle else { return }
            withAnimation(welcomeSettle) {
                settled = true
                onReady()
            }
        }
    }

    /// Steps the drawing from 0 to 1 by hand, frame by frame, so the glass
    /// (whose shape SwiftUI cannot animate for it) moves smoothly.
    private func run(duration: Double, _ apply: (CGFloat) -> Void) async {
        let start = Date.now
        while !Task.isCancelled {
            let t = min(1, Date.now.timeIntervalSince(start) / duration)
            apply(CGFloat(t))
            if t >= 1 { break }
            try? await Task.sleep(for: .milliseconds(8))
        }
    }
}

private func easeInOut(_ t: CGFloat) -> CGFloat {
    t < 0.5 ? 2 * t * t : 1 - pow(-2 * t + 2, 2) / 2
}

/// The Z-Sync mark, drawn in white Liquid Glass. Over `progress` 0...1 (1.6 s)
/// both rings draw together, one each way round, eased in and out.
private struct DrawnMark: View {
    var progress: CGFloat
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        // One ring each way round: both start together and close together.
        let shape = MarkShape(left: easeInOut(progress), right: easeInOut(progress))
        // Plain white: the glass lets the green fog through, which already
        // warms it about as much as the title.
        let tint = Color.white.opacity(scheme == .dark ? 0.5 : 0.7)
        // Glass clearly tinted, but still letting the fog through.
        if #available(iOS 26.0, *) {
            Color.clear
                .glassEffect(.regular.tint(tint), in: shape)
                .shadow(color: .black.opacity(0.05), radius: 6, y: 2)
        } else {
            Color.clear
                .background(.ultraThinMaterial, in: shape)
                .overlay(shape.fill(welcomeInk(scheme).opacity(0.6)))
                .shadow(color: .black.opacity(0.06), radius: 6, y: 2)
        }
    }
}

/// The two rings of the mark as one filled shape: equal ellipses, measured
/// on the 1024-point app icon, the right one in front of the left with a thin
/// gap around it. The left one draws from the bottom, the right one from the
/// top, the right one the other way round.
private struct MarkShape: Shape {
    var left: CGFloat
    var right: CGFloat

    var animatableData: AnimatablePair<CGFloat, CGFloat> {
        get { AnimatablePair(left, right) }
        set {
            left = newValue.first
            right = newValue.second
        }
    }

    private static let radii = CGSize(width: 237, height: 354)

    func path(in rect: CGRect) -> Path {
        let k = rect.width / 1024
        guard left > 0 || right > 0 else { return Path() }
        let line = StrokeStyle(lineWidth: 80 * k, lineCap: .round)
        let leftRing = ring(CGPoint(x: 425, y: 508), start: 90, clockwise: false, k: k, in: rect)
            .trimmedPath(from: 0, to: left)
        let rightRing = ring(CGPoint(x: 598, y: 513), start: -90, clockwise: true, k: k, in: rect)
            .trimmedPath(from: 0, to: right)
        guard right > 0 else { return leftRing.strokedPath(line) }
        let gap = rightRing.strokedPath(StrokeStyle(lineWidth: 112 * k, lineCap: .round))
        return leftRing.strokedPath(line).subtracting(gap).union(rightRing.strokedPath(line))
    }

    private func ring(_ center: CGPoint, start: Double, clockwise: Bool, k: CGFloat, in rect: CGRect) -> Path {
        var path = Path()
        path.addArc(
            center: .zero,
            radius: 1,
            startAngle: .degrees(start),
            endAngle: .degrees(start + (clockwise ? -360 : 360)),
            clockwise: clockwise
        )
        return path.applying(
            CGAffineTransform(scaleX: Self.radii.width * k, y: Self.radii.height * k)
                .concatenating(CGAffineTransform(translationX: rect.minX + center.x * k, y: rect.minY + center.y * k))
        )
    }
}

// MARK: - More previews

/// A phone screen without the phone: the page at screen size, rounded like
/// the display, scaled into its space.
private struct PreviewScreen<Content: View>: View {
    var size: CGSize = PreviewSize.screen
    @ViewBuilder var content: () -> Content

    var body: some View {
        FitScaled(size: size) {
            content()
                .frame(width: size.width, height: size.height)
                .clipShape(RoundedRectangle(cornerRadius: 54, style: .continuous))
                .shadow(color: .black.opacity(0.18), radius: 30, y: 14)
        }
    }
}

/// The previews' screen: wider and less tall than a phone, so the scenes
/// read better at the small size they get.
private enum PreviewSize {
    static let screen = CGSize(width: 400, height: 620)
    static var width: CGFloat { screen.width }
    static var height: CGFloat { screen.height }
}

/// A finger on the screen.
private struct Fingertip: View {
    var body: some View {
        Circle()
            .fill(Color.black.opacity(0.22))
            .frame(width: 54, height: 54)
            .background(Circle().fill(Color.black.opacity(0.08)).padding(-12))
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
private struct AuroraArticle: View {
    var linkHighlighted = false

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            AuroraPicture()
                .frame(width: PreviewSize.width, height: 180)
            VStack(alignment: .leading, spacing: 12) {
                Text(verbatim: "ICELAND GUIDE")
                    .font(.system(size: 13, weight: .semibold))
                    .tracking(1.2)
                    .foregroundStyle(Color(white: 0.45))
                Text(verbatim: "Chasing the northern lights")
                    .font(.system(size: 31, weight: .bold, design: .serif))
                    .foregroundStyle(Color(white: 0.1))
                TextLines(widths: [342, 320, 330], height: 10)
                Text(verbatim: "Þingvellir National Park")
                    .font(.system(size: 19, weight: .semibold, design: .serif))
                    .underline()
                    .foregroundStyle(Color(red: 0.12, green: 0.36, blue: 0.7))
                    .padding(.horizontal, 4)
                    .background(RoundedRectangle(cornerRadius: 6).fill(Color.blue.opacity(linkHighlighted ? 0.15 : 0)))
                    .padding(.horizontal, -4)
                TextLines(widths: [330, 300, 342, 210, 320, 280], height: 10)
            }
            .padding(.horizontal, 24)
            .padding(.top, 22)
            Spacer(minLength: 0)
        }
        .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .top)
        .background(Color.white)
    }
}

/// A video site, the second tab.
private struct VideoPage: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 8) {
                asset("fav-youtube", size: 30, radius: 6)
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
            TextLines(widths: [220], height: 10).padding(.horizontal, 20)
            LinearGradient(colors: [Color(red: 0.25, green: 0.52, blue: 0.72), Color(red: 0.16, green: 0.30, blue: 0.48)], startPoint: .topLeading, endPoint: .bottomTrailing)
                .frame(height: 220)
            Spacer(minLength: 0)
        }
        .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .top)
        .background(Color.white)
    }
}

/// A code site, the third tab.
private struct CodePage: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(spacing: 10) {
                asset("fav-github", size: 30, radius: 15)
                Text(verbatim: "aurora-forecast").font(.system(size: 20, weight: .semibold))
            }
            .padding(.top, 64)
            TextLines(widths: [300, 240], height: 10)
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
        .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .top)
        .background(Color.white)
    }
}

/// The browser's chrome as `MiniBrowserChrome` lays it out: the address bar
/// over the dock. `swipe` moves the bar the way a swipe on it does, the next
/// page's bar coming in beside it; `overview` turns the dock into the tab
/// switcher's and lets the bar go.
private struct BrowserChromeMock: View {
    var domains: [String]
    var swipe: CGFloat = 0
    var overview: CGFloat = 0
    var pageCount: Int = 3
    @Environment(\.colorScheme) private var scheme

    /// The bars move with their pages, a screen and a gap apart, so the
    /// last one is fully gone once the next is in.
    private static let barSpan: CGFloat = PreviewSize.width + 12
    private static let barWidth: CGFloat = PreviewSize.width - 32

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
private struct BrowserScene: View {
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

    private static let screen = PreviewSize.screen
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
        }
        .frame(width: Self.screen.width, height: Self.screen.height)
    }

    @ViewBuilder
    private func page(_ index: Int) -> some View {
        switch index {
        case 0: AuroraArticle()
        case 1: VideoPage()
        default: CodePage()
        }
    }

    private func header(_ index: Int) -> some View {
        HStack(spacing: 6) {
            asset(Self.titles[index].1, size: 18, radius: 5)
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
private struct PeekPreview: View {
    /// 0 page, 1 finger down, 2 card open, 3 finger on the card, 4 scrolled.
    @State private var step = 0

    var body: some View {
        PreviewScreen {
            ZStack {
                AuroraArticle(linkHighlighted: step == 1)
                // The page's own bar steps back while the preview is open:
                // only the preview's glass buttons stay.
                BrowserChromeMock(domains: ["aurora-guide.com"])
                    .frame(maxHeight: .infinity, alignment: .bottom)
                    .opacity(step >= 2 ? 0 : 1)
                    .scaleEffect(step >= 2 ? 0.92 : 1, anchor: .bottom)
                Color.black.opacity(step >= 2 ? 0.28 : 0)
                card
                    .scaleEffect(step >= 2 ? 1 : 0.1, anchor: UnitPoint(x: 0.3, y: 0.66))
                    .opacity(step >= 2 ? 1 : 0)
                Fingertip()
                    .position(x: step >= 3 ? 220 : 130, y: step == 4 ? 210 : (step == 3 ? 390 : 410))
                    .opacity(step == 1 || step == 3 || step == 4 ? 1 : 0)
                    .scaleEffect(step == 1 || step >= 3 ? 1 : 1.4)
            }
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(0.8))
                withAnimation(.easeOut(duration: 0.25)) { step = 1 }
                try? await Task.sleep(for: .seconds(0.7))
                withAnimation(.spring(response: 0.42, dampingFraction: 0.84)) { step = 2 }
                try? await Task.sleep(for: .seconds(1.0))
                withAnimation(.easeOut(duration: 0.25)) { step = 3 }
                try? await Task.sleep(for: .seconds(0.3))
                withAnimation(.easeInOut(duration: 0.9)) { step = 4 }
                try? await Task.sleep(for: .seconds(1.8))
                withAnimation(.spring(response: 0.38, dampingFraction: 0.9)) { step = 0 }
                try? await Task.sleep(for: .seconds(0.4))
            }
        }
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
                TextLines(widths: [290, 270, 300, 180], height: 9)
                    .padding(.horizontal, 20)
                Text(verbatim: "Best time to go")
                    .font(.system(size: 20, weight: .bold, design: .serif))
                    .foregroundStyle(Color(white: 0.1))
                    .padding(.horizontal, 20)
                    .padding(.top, 6)
                TextLines(widths: [300, 260, 290, 300, 220, 280, 240], height: 9)
                    .padding(.horizontal, 20)
            }
            .offset(y: step == 4 ? -200 : 0)
            .frame(width: 350, height: 450, alignment: .top)
            .background(Color.white)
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
private struct BookmarksPreview: View {
    @Environment(\.colorScheme) private var scheme
    @State private var drawer: CGFloat = 0
    @State private var folderOpen = false
    @State private var finger: CGPoint = CGPoint(x: 330, y: 330)
    @State private var fingerShown = false
    @State private var pressed = false

    private static let travel: CGFloat = PreviewSize.width * DrawerMotion.widthShare
    /// Where the "Iceland trip" folder row sits once the drawer is open.
    private static let folderPoint = CGPoint(x: PreviewSize.width - travel + 110, y: 136)

    var body: some View {
        PreviewScreen {
            ZStack(alignment: .topLeading) {
                bookmarksPage
                BrowserScene(swipe: 1, deck: 1, focus: 2)
                    .overlay(Color.black.opacity(0.47 * drawer))
                    .clipShape(RoundedRectangle(cornerRadius: 54 * min(1, drawer * 8), style: .continuous))
                    .shadow(color: .black.opacity(0.18 * drawer), radius: 18, x: 4)
                    .offset(x: -Self.travel * drawer)
                Fingertip()
                    .scaleEffect(pressed ? 0.8 : 1)
                    .position(finger)
                    .opacity(fingerShown ? 1 : 0)
            }
            .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .topLeading)
        }
        .task {
            while !Task.isCancelled {
                // From the front card, swipe on to the bookmarks.
                try? await Task.sleep(for: .seconds(1.1))
                finger = CGPoint(x: 330, y: 330)
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                try? await Task.sleep(for: .seconds(0.3))
                withAnimation(.spring(response: 0.55, dampingFraction: 0.9)) {
                    drawer = 1
                    finger = CGPoint(x: 40, y: 330)
                }
                try? await Task.sleep(for: .seconds(0.35))
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = false }
                // Tap the folder open.
                try? await Task.sleep(for: .seconds(0.7))
                await tap(at: Self.folderPoint)
                withAnimation(.easeInOut(duration: 0.4)) { folderOpen = true }
                try? await Task.sleep(for: .seconds(2.2))
                // Tap it closed again.
                await tap(at: Self.folderPoint)
                withAnimation(.easeInOut(duration: 0.4)) { folderOpen = false }
                // Swipe back to the tabs.
                try? await Task.sleep(for: .seconds(0.9))
                finger = CGPoint(x: 30, y: 330)
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                try? await Task.sleep(for: .seconds(0.3))
                withAnimation(.spring(response: 0.55, dampingFraction: 0.9)) {
                    drawer = 0
                    finger = CGPoint(x: 330, y: 330)
                }
                try? await Task.sleep(for: .seconds(0.35))
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = false }
            }
        }
    }

    /// The finger comes down on a point, presses, and lifts.
    private func tap(at point: CGPoint) async {
        finger = point
        withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
        try? await Task.sleep(for: .seconds(0.35))
        withAnimation(.easeOut(duration: 0.12)) { pressed = true }
        try? await Task.sleep(for: .seconds(0.14))
        withAnimation(.easeOut(duration: 0.15)) { pressed = false }
        withAnimation(.easeOut(duration: 0.2).delay(0.15)) { fingerShown = false }
    }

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
        .padding(.leading, PreviewSize.width - Self.travel)
        .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .topLeading)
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
            asset(icon, size: 22, radius: 5).frame(width: 24)
            Text(verbatim: title).font(.system(size: 17, weight: .medium)).lineLimit(1)
            Spacer()
        }
        .padding(.horizontal, BookmarksPageView.rowPadding)
        .frame(height: BookmarksPageView.rowHeight)
    }
}

/// The search layer as it opens, the same parts as on the first page: new
/// essentials drop into the grid one by one.
private struct EssentialsPreview: View {
    @State private var count = 3

    var body: some View {
        PreviewScreen {
            ZStack(alignment: .bottom) {
                AuroraArticle()
                    .frame(width: PreviewSize.width, height: PreviewSize.height, alignment: .top)
                    .clipped()
                Color.black.opacity(0.12)
                // The keyboard up under the field says "search" at a glance.
                SearchLayerMock(essentials: Array(SearchLayerMock.coolSites.prefix(count)), text: "", rows: [], keyboard: true)
                    .frame(width: PreviewSize.width - 16)
                .padding(.bottom, 8)
            }
        }
        .animation(.spring(response: 0.45, dampingFraction: 0.75), value: count)
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1.0))
                for next in 4...6 {
                    count = next
                    try? await Task.sleep(for: .seconds(0.6))
                }
                try? await Task.sleep(for: .seconds(2.0))
                // They leave the way they came, and the run starts over.
                for next in (3...5).reversed() {
                    count = next
                    try? await Task.sleep(for: .seconds(0.45))
                }
            }
        }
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

/// One run through both gestures, the way the app moves: a swipe on the
/// address bar takes the bar and the page along to the next tab, then a pull
/// up on the bar shrinks the page into the tab switcher's deck.
private struct GesturesPreview: View {
    @State private var swipe: CGFloat = 0
    @State private var deck: CGFloat = 0
    @State private var finger = CGPoint(x: 300, y: 520)
    @State private var fingerShown = false
    @State private var pressed = false

    var body: some View {
        PreviewScreen {
            ZStack(alignment: .topLeading) {
                BrowserScene(swipe: swipe, deck: deck, showsHeaders: false)
                Fingertip()
                    .scaleEffect(pressed ? 0.8 : 1)
                    .position(finger)
                    .opacity(fingerShown ? 1 : 0)
            }
        }
        .task {
            while !Task.isCancelled {
                // Swipe the bar to the next tab.
                try? await Task.sleep(for: .seconds(0.9))
                finger = CGPoint(x: 300, y: 520)
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                try? await Task.sleep(for: .seconds(0.25))
                withAnimation(.spring(response: 0.6, dampingFraction: 0.92)) {
                    swipe = 1
                    finger = CGPoint(x: 80, y: 520)
                }
                try? await Task.sleep(for: .seconds(0.45))
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = false }
                // Pull the bar up into the tab switcher.
                try? await Task.sleep(for: .seconds(0.9))
                finger = CGPoint(x: 200, y: 520)
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                try? await Task.sleep(for: .seconds(0.25))
                withAnimation(.spring(response: 0.6, dampingFraction: 0.88)) {
                    deck = 1
                    finger = CGPoint(x: 210, y: 400)
                }
                try? await Task.sleep(for: .seconds(0.45))
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = false }
                // Tap the card to go back into the tab.
                try? await Task.sleep(for: .seconds(1.2))
                finger = CGPoint(x: 200, y: 290)
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                try? await Task.sleep(for: .seconds(0.3))
                withAnimation(.easeOut(duration: 0.12)) { pressed = true }
                try? await Task.sleep(for: .seconds(0.14))
                withAnimation(.easeOut(duration: 0.15)) { pressed = false }
                withAnimation(.spring(response: 0.55, dampingFraction: 0.9)) { deck = 0 }
                withAnimation(.easeOut(duration: 0.2).delay(0.1)) { fingerShown = false }
                // And swipe back to where it all began.
                try? await Task.sleep(for: .seconds(1.0))
                finger = CGPoint(x: 100, y: 520)
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                try? await Task.sleep(for: .seconds(0.25))
                withAnimation(.spring(response: 0.6, dampingFraction: 0.92)) {
                    swipe = 0
                    finger = CGPoint(x: 320, y: 520)
                }
                try? await Task.sleep(for: .seconds(0.45))
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = false }
            }
        }
    }
}

#Preview {
    OnboardingV2View(onFinish: {})
}

// MARK: - Shared pieces

// MARK: - Backdrop

/// The tab switcher's Nebelwald fog, turned up: the same greens and the same
/// grain, but strong enough to see, and drifting slowly. It also gives the
/// glass on top something to bend.
private struct OnboardingBackdrop: View {
    @Environment(\.colorScheme) private var scheme
    @Environment(\.displayScale) private var displayScale
    @State private var drift = false

    private static let sage = Color(red: 0xA9 / 255, green: 0xC9 / 255, blue: 0xB8 / 255)
    private static let sand = Color(red: 0xE8 / 255, green: 0xD5 / 255, blue: 0xBF / 255)

    var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height
            ZStack {
                Nebelwald.base(scheme)
                ZStack {
                    blob(Nebelwald.fog, size: w * 1.15, x: drift ? -0.05 : 0.12, y: drift ? 0.08 : 0.0, in: geo.size)
                    blob(Self.sage, size: w * 1.0, x: drift ? 1.0 : 0.85, y: drift ? 0.30 : 0.42, in: geo.size)
                    blob(Self.sand, size: w * 0.9, x: drift ? 0.15 : 0.3, y: drift ? 0.70 : 0.62, in: geo.size)
                    blob(Nebelwald.fog, size: w * 1.1, x: drift ? 0.95 : 0.75, y: drift ? 1.02 : 0.92, in: geo.size)
                    blob(.white, size: w * 0.8, x: 0.5, y: drift ? 0.42 : 0.5, in: geo.size)
                }
                .blur(radius: 60)
                .opacity(scheme == .dark ? 0.22 : 0.55)
                if let tile = scheme == .dark ? Nebelwald.darkGrain : Nebelwald.lightGrain {
                    Image(decorative: tile, scale: displayScale)
                        .resizable(resizingMode: .tile)
                        .opacity(scheme == .dark ? 0.03 : 0.06)
                        .blendMode(scheme == .dark ? .screen : .multiply)
                }
            }
            .frame(width: w, height: h)
            .clipped()
        }
        .allowsHitTesting(false)
        .onAppear {
            withAnimation(.easeInOut(duration: 9).repeatForever(autoreverses: true)) { drift = true }
        }
    }

    private func blob(_ color: Color, size: CGFloat, x: CGFloat, y: CGFloat, in canvas: CGSize) -> some View {
        Circle()
            .fill(color)
            .frame(width: size, height: size)
            .position(x: canvas.width * x, y: canvas.height * y)
    }
}

// MARK: - Glass

extension View {
    /// One Liquid Glass element of the onboarding: regular glass on the given
    /// shape, with a soft lift. Nothing drawn inside it.
    @ViewBuilder
    fileprivate func onboardingGlass<S: Shape>(_ shape: S, interactive: Bool = false) -> some View {
        if #available(iOS 26.0, *) {
            self
                .glassEffect(interactive ? .regular.interactive() : .regular, in: shape)
                .shadow(color: .black.opacity(0.10), radius: 16, y: 6)
        } else {
            self
                .background(.ultraThinMaterial, in: shape)
                .shadow(color: .black.opacity(0.10), radius: 16, y: 6)
        }
    }
}

private let cardShape = RoundedRectangle(cornerRadius: 26, style: .continuous)

/// A choice that is its own glass element: icon, title, one line under it,
/// check on the right.
private struct GlassChoiceCard<Icon: View>: View {
    let title: String
    let detail: String
    let selected: Bool
    let action: () -> Void
    @ViewBuilder var icon: () -> Icon

    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let ink = Palette.ink(scheme)
        Button(action: action) {
            HStack(spacing: 14) {
                icon().frame(width: 40, height: 40)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: title)
                        .zenFont(17, weight: .semibold, design: .rounded)
                        .foregroundStyle(ink)
                    Text(verbatim: detail)
                        .zenFont(14, design: .rounded)
                        .foregroundStyle(ink.opacity(0.55))
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 8)
                CheckMark(on: selected)
            }
            .padding(.leading, 14)
            .padding(.trailing, 18)
            .frame(maxWidth: .infinity, minHeight: 68)
            .contentShape(cardShape)
            .onboardingGlass(cardShape, interactive: true)
        }
        .buttonStyle(.plain)
    }
}


// MARK: - Ads, trackers, cookie banners

/// A page full of ads, as a glass card: a sale banner, a sponsored product,
/// a video ad and an app banner stuck to the bottom. One after the other
/// they fold away and the blocked count goes up. With "Block ads" off they
/// stay.
/// How wide the ads and tidy-tabs demos stand on screen, so both pages
/// look alike.
private let demoWidth: CGFloat = 316

private struct AdBlockDemo: View {
    let blocking: Bool
    /// Cookie banners get an answer: the banner at the bottom goes too.
    let cookieBanners: Bool
    @Environment(\.colorScheme) private var scheme
    /// How far the clean-up is: 1 the cookie banner, then the ads in order.
    @State private var blocked = 0

    private static let adCount = 4
    private static let designHeight: CGFloat = 340

    var body: some View {
        let shown = blocking ? blocked : 0
        let bannerGone = cookieBanners && blocked >= 1
        let ink = Palette.ink(scheme)
        // As wide as the page allows; only the height scales it down, and
        // then the width grows back so the page still fills the row.
        GeometryReader { geo in
            let scale = min(1, geo.size.height / Self.designHeight)
            let width = min(geo.size.width - 40, demoWidth) / scale
            let inner = width - 36
            ZStack(alignment: .bottom) {
                VStack(alignment: .leading, spacing: 10) {
                    saleBanner.folded(shown >= 2, height: 54)
                    Text(verbatim: "Chasing the northern lights")
                        .font(.system(size: 19, weight: .bold, design: .serif))
                    TextLines(widths: Self.lines([0.96, 0.88, 0.93], inner), height: 7)
                    productAd.folded(shown >= 3, height: 62)
                    TextLines(widths: Self.lines([0.94, 0.85], inner), height: 7)
                    videoAd.folded(shown >= 4, height: 64)
                    TextLines(widths: Self.lines([0.91, 0.96, 0.7, 0.93, 0.84], inner), height: 7)
                    Text(verbatim: "When to go")
                        .font(.system(size: 15, weight: .bold, design: .serif))
                    TextLines(widths: Self.lines([0.94, 0.88, 0.96, 0.78, 0.92, 0.85, 0.67], inner), height: 7)
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 18)
                .padding(.top, 18)
                .frame(width: width, height: Self.designHeight, alignment: .topLeading)

                cookieBanner
                    .offset(y: bannerGone ? 120 : 0)
                    .opacity(bannerGone ? 0 : 1)
            }
            .foregroundStyle(ink)
            .frame(width: width, height: Self.designHeight)
            .clipShape(RoundedRectangle(cornerRadius: 30, style: .continuous))
            .onboardingGlass(RoundedRectangle(cornerRadius: 30, style: .continuous))
            .scaleEffect(scale)
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .task(id: blocking || cookieBanners) {
            blocked = 0
            guard blocking || cookieBanners else { return }
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1.2))
                for next in 1...Self.adCount {
                    withAnimation(.spring(response: 0.42, dampingFraction: 0.82)) { blocked = next }
                    try? await Task.sleep(for: .seconds(0.55))
                }
                try? await Task.sleep(for: .seconds(2.2))
                withAnimation(.easeInOut(duration: 0.45)) { blocked = 0 }
            }
        }
    }

    /// Text lines as shares of the column, so they fill any width.
    private static func lines(_ shares: [CGFloat], _ width: CGFloat) -> [CGFloat] {
        shares.map { $0 * width }
    }

    private var saleBanner: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: "SPRING SALE")
                    .font(.system(size: 9, weight: .heavy))
                    .tracking(0.8)
                    .opacity(0.85)
                Text(verbatim: "20% off everything")
                    .font(.system(size: 16, weight: .heavy, design: .rounded))
            }
            Spacer(minLength: 0)
            Text(verbatim: "Shop now")
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(Color(red: 0.85, green: 0.27, blue: 0.2))
                .padding(.horizontal, 10)
                .frame(height: 26)
                .background(Capsule().fill(.white))
        }
        .foregroundStyle(.white)
        .padding(.horizontal, 12)
        .frame(height: 54)
        .background(
            LinearGradient(
                colors: [Color(red: 0.98, green: 0.45, blue: 0.24), Color(red: 0.9, green: 0.2, blue: 0.42)],
                startPoint: .leading,
                endPoint: .trailing
            ),
            in: RoundedRectangle(cornerRadius: 12, style: .continuous)
        )
        .overlay(alignment: .topTrailing) { adTag }
    }

    private var productAd: some View {
        HStack(spacing: 10) {
            ZStack {
                RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .fill(Color(red: 0.92, green: 0.9, blue: 0.86))
                Image(systemName: "headphones")
                    .font(.system(size: 22, weight: .semibold))
                    .foregroundStyle(Color(white: 0.25))
            }
            .frame(width: 46, height: 46)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: "Sponsored")
                    .font(.system(size: 9, weight: .semibold))
                    .foregroundStyle(Color(white: 0.5))
                Text(verbatim: "Noise-cancelling headphones")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(Color(white: 0.12))
                    .lineLimit(1)
                Text(verbatim: "$129 · Free shipping")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundStyle(Color(red: 0.1, green: 0.5, blue: 0.3))
            }
            Spacer(minLength: 0)
            Text(verbatim: "Buy")
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(.white)
                .padding(.horizontal, 12)
                .frame(height: 26)
                .background(Capsule().fill(Color(red: 0.16, green: 0.4, blue: 0.85)))
        }
        .padding(8)
        .frame(height: 62)
        .background(Color.white, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private var videoAd: some View {
        ZStack(alignment: .bottomLeading) {
            LinearGradient(
                colors: [Color(red: 0.13, green: 0.17, blue: 0.35), Color(red: 0.38, green: 0.2, blue: 0.55)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            Image(systemName: "play.fill")
                .font(.system(size: 16, weight: .bold))
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            Text(verbatim: "Try Premium free for 30 days")
                .font(.system(size: 11, weight: .bold))
                .foregroundStyle(.white)
                .padding(8)
        }
        .frame(height: 64)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .overlay(alignment: .topTrailing) { adTag }
    }

    /// The cookie pop-up stuck to the bottom of the page.
    private var cookieBanner: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "shield.lefthalf.filled")
                    .font(.system(size: 12, weight: .bold))
                Text(verbatim: "We value your privacy")
                    .font(.system(size: 13, weight: .bold))
            }
            Text(verbatim: "We and our 847 partners use cookies to personalise ads.")
                .font(.system(size: 10, weight: .medium))
                .opacity(0.65)
                .lineLimit(1)
            HStack(spacing: 8) {
                Text(verbatim: "Settings")
                    .font(.system(size: 11, weight: .bold))
                    .frame(maxWidth: .infinity)
                    .frame(height: 26)
                    .background(Capsule().stroke(Color(white: 0.75), lineWidth: 1))
                Text(verbatim: "Accept all")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .frame(height: 26)
                    .background(Capsule().fill(Color(red: 0.16, green: 0.4, blue: 0.85)))
            }
        }
        .foregroundStyle(Color(white: 0.12))
        .padding(.horizontal, 14)
        .padding(.top, 12)
        .padding(.bottom, 14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.white.shadow(.drop(color: .black.opacity(0.14), radius: 10, y: -2)))
    }

    private var adTag: some View {
        Text(verbatim: "Ad")
            .font(.system(size: 8, weight: .heavy))
            .foregroundStyle(.white)
            .padding(.horizontal, 4)
            .frame(height: 13)
            .background(Color.black.opacity(0.35), in: RoundedRectangle(cornerRadius: 3))
            .padding(5)
    }
}

private extension View {
    /// An ad the blocker took out: it folds to nothing and the page closes
    /// up behind it.
    func folded(_ gone: Bool, height: CGFloat) -> some View {
        self
            .scaleEffect(gone ? 0.94 : 1)
            .opacity(gone ? 0 : 1)
            .frame(height: gone ? 0 : height, alignment: .top)
            .clipped()
            .padding(.vertical, gone ? -5 : 0)
    }
}

// MARK: - Small parts

private struct CheckMark: View {
    let on: Bool
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let ink = Palette.ink(scheme)
        ZStack {
            Circle()
                .strokeBorder(ink.opacity(0.2), lineWidth: 1.5)
                .opacity(on ? 0 : 1)
            Circle()
                .fill(Palette.accent(scheme))
                .overlay {
                    Image(systemName: "checkmark")
                        .font(.system(size: 11, weight: .heavy))
                        .foregroundStyle(Palette.onAccent(scheme))
                }
                .scaleEffect(on ? 1 : 0.4)
                .opacity(on ? 1 : 0)
        }
        .frame(width: 22, height: 22)
        .animation(.spring(response: 0.3, dampingFraction: 0.7), value: on)
    }
}

private struct RowDivider: View {
    var leading: CGFloat = 16
    var body: some View {
        Rectangle()
            .fill(Color.primary.opacity(0.07))
            .frame(height: 1)
            .padding(.leading, leading)
    }
}

private func asset(_ name: String, size: CGFloat, radius: CGFloat? = nil) -> some View {
    Image(name)
        .resizable()
        .interpolation(.high)
        .scaledToFill()
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: radius ?? size * 0.22, style: .continuous))
}

/// Lays a view out at its design size and scales it into the space it gets,
/// the way `SearchLayerPreview` shows the real search layer smaller.
private struct FitScaled<Content: View>: View {
    let size: CGSize
    @ViewBuilder var content: () -> Content

    var body: some View {
        GeometryReader { geo in
            let scale = min(1, geo.size.width / size.width, geo.size.height / size.height)
            content()
                .frame(width: size.width, height: size.height)
                .scaleEffect(scale)
                .frame(width: geo.size.width, height: geo.size.height)
        }
    }
}


// MARK: - Zen fork: the same space on the computer and on the phone

/// Like the picture on the website: Zen's sidebar on a laptop, the same space
/// in Z-Sync on a phone in front of it. A tab opened on the computer shows up
/// on the phone a moment later.
private struct ZenDevicesIllustration: View {
    @Environment(\.colorScheme) private var scheme
    @State private var onLaptop = false
    @State private var onPhone = false

    private static let theme = zenPictureTheme

    var body: some View {
        // As on the website: the whole iPhone in front, the laptop beside it,
        // cut off by the edge.
        FitScaled(size: CGSize(width: 360, height: 420)) {
            ZStack(alignment: .topLeading) {
                laptop.offset(x: 222, y: 14)
                phone.offset(x: 8, y: 4)
            }
            // The laptop runs on past the edge of the screen.
            .frame(width: 360, height: 420, alignment: .topLeading)
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1.2))
                withAnimation(.spring(response: 0.45, dampingFraction: 0.8)) { onLaptop = true }
                try? await Task.sleep(for: .seconds(0.9))
                withAnimation(.spring(response: 0.45, dampingFraction: 0.8)) { onPhone = true }
                try? await Task.sleep(for: .seconds(2.8))
                withAnimation(.easeInOut(duration: 0.35)) { onLaptop = false; onPhone = false }
            }
        }
    }

    private var laptop: some View {
        let screen = RoundedRectangle(cornerRadius: 14, style: .continuous)
        let line = Color.black.opacity(0.32)
        return HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 6) {
                    ForEach(0..<3, id: \.self) { _ in
                        Circle().fill(Color.black.opacity(0.16)).frame(width: 9, height: 9)
                    }
                    Image(systemName: "sidebar.left").font(.system(size: 11)).foregroundStyle(line)
                        .padding(.leading, 4)
                    Spacer()
                    Image(systemName: "arrow.left").font(.system(size: 11)).foregroundStyle(line)
                    Image(systemName: "arrow.right").font(.system(size: 11)).foregroundStyle(line)
                }
                .padding(.bottom, 2)
                RoundedRectangle(cornerRadius: 9, style: .continuous)
                    .fill(Color.black.opacity(0.05))
                    .frame(height: 26)
                SidebarSpace(showsNewTab: onLaptop)
            }
            .padding(14)
            .frame(width: 200, alignment: .topLeading)
            .frame(maxHeight: .infinity, alignment: .top)
            // A plain gradient: the app's space background reaches past the
            // safe area and would spill out of the device.
            .background(zenPictureGradient)
            Rectangle().fill(Color.white)
        }
        .environment(\.colorScheme, .light)
        .clipShape(screen)
        .padding(8)
        .frame(width: 330, height: 420)
        .background(RoundedRectangle(cornerRadius: 22, style: .continuous).fill(Color(white: 0.1)))
        .shadow(color: .black.opacity(0.16), radius: 18, y: 8)
    }

    /// An iPhone 17 Pro in front view: titanium rim, black bezel, island.
    private var phone: some View {
        let width: CGFloat = 196, height: CGFloat = 404
        let ink = Color.black.opacity(0.75)
        let display = VStack(alignment: .leading, spacing: 10) {
            // Status bar with the island between time and icons.
            HStack(spacing: 0) {
                Text(verbatim: "9:41")
                    .font(.system(size: 11, weight: .semibold))
                    .frame(width: 46)
                Spacer()
                Capsule().fill(Color.black).frame(width: 58, height: 17)
                Spacer()
                HStack(spacing: 3) {
                    Image(systemName: "cellularbars")
                    Image(systemName: "wifi")
                    Image(systemName: "battery.100")
                }
                .font(.system(size: 8.5, weight: .semibold))
                .frame(width: 46)
            }
            .foregroundStyle(ink)
            .padding(.top, 9)
            .padding(.horizontal, -4)
            // Archive, search, settings.
            HStack(spacing: 6) {
                Image(systemName: "archivebox")
                    .frame(width: 24, height: 24)
                    .background(RoundedRectangle(cornerRadius: 7, style: .continuous).fill(Color.black.opacity(0.05)))
                HStack(spacing: 4) {
                    Image(systemName: "magnifyingglass")
                    Text(verbatim: "Search…").font(.system(size: 10, design: .rounded))
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 7)
                .frame(height: 24)
                .background(RoundedRectangle(cornerRadius: 7, style: .continuous).fill(Color.black.opacity(0.05)))
                Image(systemName: "gearshape")
                    .frame(width: 24, height: 24)
            }
            .font(.system(size: 10, weight: .medium))
            .foregroundStyle(Color.black.opacity(0.45))
            SidebarSpace(showsNewTab: onPhone)
            Spacer(minLength: 0)
            // Space dots.
            HStack(spacing: 14) {
                Image("zen-leaf").renderingMode(.template).resizable().scaledToFit()
                    .frame(width: 11, height: 11).foregroundStyle(Palette.accent(.light))
                Circle().fill(Color.black.opacity(0.2)).frame(width: 6, height: 6)
                Circle().fill(Color.black.opacity(0.2)).frame(width: 6, height: 6)
            }
            .frame(maxWidth: .infinity)
            .padding(.bottom, 16)
        }
        .padding(.horizontal, 12)
        .frame(width: width - 14, height: height - 14)
        // A plain gradient: the app's space background reaches past the
            // safe area and would spill out of the device.
            .background(zenPictureGradient)
        .environment(\.colorScheme, .light)
        .clipShape(RoundedRectangle(cornerRadius: 37, style: .continuous))

        return display
            .padding(5)
            .background(RoundedRectangle(cornerRadius: 42, style: .continuous).fill(Color.black))
            .overlay(
                // The titanium rim.
                RoundedRectangle(cornerRadius: 43.5, style: .continuous)
                    .strokeBorder(
                        LinearGradient(
                            colors: [Color(white: 0.62), Color(white: 0.36), Color(white: 0.55)],
                            startPoint: .topLeading, endPoint: .bottomTrailing
                        ),
                        lineWidth: 2.5
                    )
                    .padding(-2)
            )
            .background(alignment: .topLeading) {
                // Action button and volume on the left, power on the right.
                ZStack(alignment: .topLeading) {
                    sideButton(height: 18).offset(x: -4.5, y: 70)
                    sideButton(height: 32).offset(x: -4.5, y: 100)
                    sideButton(height: 32).offset(x: -4.5, y: 140)
                    sideButton(height: 48).offset(x: width - 0.5, y: 116)
                }
            }
            .frame(width: width, height: height)
            .shadow(color: .black.opacity(0.22), radius: 20, y: 12)
    }

    private func sideButton(height: CGFloat) -> some View {
        RoundedRectangle(cornerRadius: 1.5).fill(Color(white: 0.4)).frame(width: 3, height: height)
    }
}

/// The Zen space in the pictures: the light mint-to-cream of a real space
/// in the app (as on the website), so it reads as the app's own screen and
/// stands apart from the deeper fog around it.
private let zenPictureTheme = ZenSpaceTheme(gradientColors: ["#D3E6D2", "#F3E9DA"], opacity: 0.85)

/// The same colors as a plain gradient, for the devices on the Zen question.
private let zenPictureGradient = LinearGradient(
    colors: [Color(red: 0.84, green: 0.91, blue: 0.83), Color(red: 0.95, green: 0.92, blue: 0.86)],
    startPoint: .top, endPoint: .bottom
)

/// One Zen space as the sidebar shows it: essentials, the space name, pinned tabs.
private struct SidebarSpace: View {
    var showsNewTab: Bool
    @Environment(\.colorScheme) private var scheme

    private let essentials = ["fav-discord", "fav-nytimes", "fav-chatgpt", "fav-reddit", "fav-github", "fav-youtube"]
    private let pinned = [("ChatGPT", "fav-chatgpt"), ("YouTube", "fav-youtube"), ("Google Docs", "fav-googledocs")]

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(alignment: .leading, spacing: 9) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 5), count: 3), spacing: 5) {
                ForEach(essentials, id: \.self) { icon in
                    asset(icon, size: 14)
                        .frame(maxWidth: .infinity)
                        .frame(height: 30)
                        .background(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .fill(scheme == .dark ? Color.white.opacity(0.08) : Color.black.opacity(0.05))
                        )
                }
            }
            HStack(spacing: 6) {
                Image("zen-leaf")
                    .renderingMode(.template)
                    .resizable()
                    .scaledToFit()
                    .frame(width: 13, height: 13)
                    .foregroundStyle(Palette.accent(scheme))
                Text(verbatim: "Personal")
                    .font(.system(size: 13, weight: .bold, design: .rounded))
            }
            .padding(.top, 2)
            ForEach(pinned, id: \.0) { title, icon in
                HStack(spacing: 7) {
                    asset(icon, size: 13)
                    Text(verbatim: title).font(.system(size: 12, weight: .medium, design: .rounded))
                }
            }
            Rectangle().fill(ink.opacity(0.15)).frame(height: 1)
            if showsNewTab {
                HStack(spacing: 7) {
                    asset("OnboardingCafe", size: 13, radius: 3)
                    Text(verbatim: "Quiet cafés in Lisbon")
                        .font(.system(size: 12, weight: .semibold, design: .rounded))
                        .lineLimit(1)
                }
                .padding(.vertical, 4)
                .padding(.horizontal, 6)
                .background(RoundedRectangle(cornerRadius: 8).fill(Color.white.opacity(0.55)))
                .padding(.horizontal, -6)
                .transition(.asymmetric(insertion: .scale(scale: 0.6, anchor: .leading).combined(with: .opacity), removal: .opacity))
            }
        }
        .foregroundStyle(ink)
    }
}


private struct TextLines: View {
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

