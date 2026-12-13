import SwiftUI

/// Like the picture on the website: Zen's sidebar on a laptop, the same space
/// in Tara Browser on a phone in front of it. A tab opened on the computer shows up
/// on the phone a moment later.
struct ZenDevicesIllustration: View {
    @State private var newTab = false

    /// Zen's window, drawn at this size and shrunk onto the screen.
    private static let window = CGSize(width: 640, height: 400)
    private static let shrink: CGFloat = 0.5
    private static let pageMargin: CGFloat = 10

    var body: some View {
        OnboardingFitScaled(size: CGSize(width: 380, height: 260)) {
            laptop
                .frame(width: 380, height: 260)
        }
        .task {
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(1.4))
                withAnimation(.spring(response: 0.45, dampingFraction: 0.8)) { newTab = true }
                try? await Task.sleep(for: .seconds(2.8))
                withAnimation(.easeInOut(duration: 0.35)) { newTab = false }
            }
        }
    }

    /// A whole MacBook: aluminium lid with a black bezel, the
    /// base under it.
    private var laptop: some View {
        let screen = CGSize(width: Self.window.width * Self.shrink, height: Self.window.height * Self.shrink)
        let bezel: CGFloat = 7
        let lidWidth = screen.width + bezel * 2
        return VStack(spacing: 0) {
            zenWindow
                .frame(width: Self.window.width, height: Self.window.height)
                .scaleEffect(Self.shrink, anchor: .topLeading)
                .frame(width: screen.width, height: screen.height, alignment: .topLeading)
                .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
                .padding(bezel)
                .background(RoundedRectangle(cornerRadius: 13, style: .continuous).fill(Color(white: 0.07)))
                .overlay(
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .strokeBorder(Color(white: 0.6), lineWidth: 1.2)
                )
            ZStack(alignment: .top) {
                UnevenRoundedRectangle(
                    topLeadingRadius: 2, bottomLeadingRadius: 10,
                    bottomTrailingRadius: 10, topTrailingRadius: 2
                )
                .fill(LinearGradient(
                    colors: [Color(white: 0.86), Color(white: 0.66)],
                    startPoint: .top, endPoint: .bottom
                ))
                .frame(width: lidWidth + 44, height: 12)
                UnevenRoundedRectangle(bottomLeadingRadius: 5, bottomTrailingRadius: 5)
                    .fill(Color(white: 0.58))
                    .frame(width: 62, height: 4)
            }
        }
        .shadow(color: .black.opacity(0.2), radius: 22, y: 14)
    }

    /// Zen as on the desktop: the space's sidebar with the window buttons and
    /// the address on top, the page floating beside it on the same gradient.
    private var zenWindow: some View {
        let line = Color.black.opacity(0.4)
        return HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 7) {
                    Circle().fill(Color(red: 1, green: 0.37, blue: 0.34)).frame(width: 11, height: 11)
                    Circle().fill(Color(red: 1, green: 0.74, blue: 0.18)).frame(width: 11, height: 11)
                    Circle().fill(Color(red: 0.16, green: 0.78, blue: 0.25)).frame(width: 11, height: 11)
                    Spacer()
                    Image(systemName: "sidebar.left")
                    Image(systemName: "arrow.left")
                    Image(systemName: "arrow.clockwise")
                }
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(line)
                HStack {
                    Text(verbatim: "aurora-guide.com")
                        .font(.system(size: 12, weight: .medium, design: .rounded))
                        .foregroundStyle(Color.black.opacity(0.6))
                    Spacer()
                }
                .padding(.horizontal, 10)
                .frame(height: 30)
                .background(RoundedRectangle(cornerRadius: 9, style: .continuous).fill(Color.black.opacity(0.05)))
                SidebarSpace(showsNewTab: newTab, listIndent: 8)
                Spacer(minLength: 0)
                HStack(spacing: 14) {
                    Image("zen-leaf").renderingMode(.template).resizable().scaledToFit()
                        .frame(width: 12, height: 12).foregroundStyle(Palette.accent(.light))
                    Circle().fill(Color.black.opacity(0.2)).frame(width: 6, height: 6)
                    Circle().fill(Color.black.opacity(0.2)).frame(width: 6, height: 6)
                }
                .frame(maxWidth: .infinity)
            }
            .padding(16)
            .frame(width: 210)
            // The page, an article column on white, with the same margin of
            // the space's gradient all the way round.
            AuroraArticle()
                .frame(width: Self.window.width - 210 - Self.pageMargin, height: Self.window.height - 2 * Self.pageMargin, alignment: .top)
                .background(Color.white)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .shadow(color: .black.opacity(0.08), radius: 6, y: 2)
                .padding([.vertical, .trailing], Self.pageMargin)
        }
        .frame(width: Self.window.width, height: Self.window.height)
        .background(zenPictureGradient)
        .environment(\.colorScheme, .light)
    }
}

/// The Zen space in the pictures: a cool periwinkle to lavender, the
/// counterpart of the onboarding's sage fog, so the space stands out on it.
private let zenPictureTheme = ZenSpaceTheme(gradientColors: ["#C9D3F2", "#E4D6EF"], opacity: 0.85)

/// The same colors as a plain gradient, for the devices on the Zen question.
private let zenPictureGradient = LinearGradient(
    colors: [Color(red: 0.79, green: 0.83, blue: 0.95), Color(red: 0.89, green: 0.84, blue: 0.94)],
    startPoint: .top, endPoint: .bottom
)

/// One Zen space as the sidebar shows it: essentials, the space name, pinned tabs.
private struct SidebarSpace: View {
    var showsNewTab: Bool
    /// How far the space name and its tabs sit in from the essentials.
    var listIndent: CGFloat = 0
    @Environment(\.colorScheme) private var scheme

    private let essentials = ["fav-discord", "fav-nytimes", "fav-chatgpt", "fav-reddit", "fav-github", "fav-youtube"]
    private let pinned = [("ChatGPT", "fav-chatgpt"), ("YouTube", "fav-youtube"), ("Google Docs", "fav-googledocs")]

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(alignment: .leading, spacing: 9) {
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 5), count: 3), spacing: 5) {
                ForEach(essentials, id: \.self) { icon in
                    onboardingAsset(icon, size: 14)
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
            .padding(.leading, listIndent)
            ForEach(pinned, id: \.0) { title, icon in
                HStack(spacing: 7) {
                    onboardingAsset(icon, size: 13)
                    Text(verbatim: title).font(.system(size: 12, weight: .medium, design: .rounded))
                }
                .padding(.leading, listIndent)
            }
            Rectangle().fill(ink.opacity(0.15)).frame(height: 1)
                .padding(.leading, listIndent)
            if showsNewTab {
                HStack(spacing: 7) {
                    onboardingAsset("OnboardingCafe", size: 13, radius: 3)
                    Text(verbatim: "Quiet cafés in Lisbon")
                        .font(.system(size: 12, weight: .semibold, design: .rounded))
                        .lineLimit(1)
                }
                .padding(.vertical, 4)
                .padding(.horizontal, 6)
                .background(RoundedRectangle(cornerRadius: 8).fill(Color.white.opacity(0.55)))
                .padding(.horizontal, -6)
                .padding(.leading, listIndent)
                .transition(.asymmetric(insertion: .scale(scale: 0.6, anchor: .leading).combined(with: .opacity), removal: .opacity))
            }
        }
        .foregroundStyle(ink)
    }
}

/// The one Zen page: the tab switcher slides aside for the spaces drawer, a
/// tab gets pinned into the space, and it all goes back.
struct ZenSyncPreview: View {
    @State private var drawer: CGFloat = 0
    @State private var pinned = false

    private static let travel = SpacesDrawerPage.travel

    var body: some View {
        MockScreen {
            ZStack(alignment: .topLeading) {
                SpacesDrawerPage(showsNewTab: pinned)
                BrowserScene(
                    swipe: 2, deck: 1, focus: 2, showsHeaders: true,
                    contentOrder: [2, 1, 0],
                    domains: ["github.com", "youtube.com", "aurora-guide.com"]
                )
                .frame(width: MockScreenSize.width, height: MockScreenSize.height)
                .overlay(Color.black.opacity(0.47 * drawer))
                .clipShape(RoundedRectangle(cornerRadius: 54 * min(1, drawer * 8), style: .continuous))
                .shadow(color: .black.opacity(0.18 * drawer), radius: 18, x: 4)
                .offset(x: -Self.travel * drawer)
            }
            .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .topLeading)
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

/// The spaces drawer as in the app, under a browser moved aside: a Zen
/// space on its own gradient, essentials on top, then the space's name and
/// its pinned tabs; the other spaces as dots.
struct SpacesDrawerPage: View {
    /// A tab just pinned, at the end of the list.
    var showsNewTab = false
    @Environment(\.colorScheme) private var scheme

    static let travel: CGFloat = MockScreenSize.width * DrawerMotion.widthShare
    private static let theme = zenPictureTheme

    var body: some View {
        let ink = Palette.ink(scheme)
        let column = (Self.travel - 40) / 2
        ZStack(alignment: .topLeading) {
            ZenSpaceGradientBackground(theme: Self.theme, scheme: scheme, darkenDots: false)
            SidebarSpace(showsNewTab: showsNewTab)
                .frame(width: column, alignment: .topLeading)
                .scaleEffect(2, anchor: .topLeading)
                .padding(.leading, MockScreenSize.width - Self.travel + 20)
                .padding(.top, 64)
            HStack(spacing: 8) {
                Circle().fill(ink).frame(width: 7, height: 7)
                Circle().fill(ink.opacity(0.25)).frame(width: 7, height: 7)
                Circle().fill(ink.opacity(0.25)).frame(width: 7, height: 7)
            }
            .frame(width: Self.travel)
            .padding(.leading, MockScreenSize.width - Self.travel)
            .frame(maxHeight: .infinity, alignment: .bottom)
            .padding(.bottom, 40)
        }
        .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .topLeading)
    }
}
