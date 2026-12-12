import SwiftUI

/// Both settings on one glass element: ads and trackers on one switch, a
/// hairline, then the cookie-banner choice.
struct PrivacyControls: View {
    /// Ads and trackers, together.
    @Binding var blockAds: Bool
    @Binding var cookies: CookieBannerMode
    @Environment(\.colorScheme) private var scheme
    @Namespace private var pill

    var body: some View {
        let ink = Palette.ink(scheme)
        VStack(spacing: 0) {
            toggleRow("onboarding.privacy.block", isOn: $blockAds)
            divider
            VStack(alignment: .leading, spacing: 10) {
                Text("onboarding.privacy.cookie_banners")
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
                                .lineLimit(1)
                                .minimumScaleFactor(0.6)
                                .padding(.horizontal, 6)
                                .frame(maxWidth: .infinity, minHeight: 40)
                                .background {
                                    if cookies == mode {
                                        Capsule().fill(ink).matchedGeometryEffect(id: "pill", in: pill)
                                    }
                                }
                                .contentShape(Capsule())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(cookies == mode ? .isSelected : [])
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
        .onboardingGlass(onboardingCardShape)
        .padding(.horizontal, 20)
    }

    private var divider: some View {
        Rectangle().fill(Palette.ink(scheme).opacity(0.08)).frame(height: 1).padding(.horizontal, 18)
    }

    private func toggleRow(_ title: LocalizedStringKey, isOn: Binding<Bool>) -> some View {
        Toggle(isOn: isOn) {
            Text(title).zenFont(17, weight: .semibold, design: .rounded)
        }
        .foregroundStyle(Palette.ink(scheme))
        .padding(.horizontal, 18)
        .padding(.vertical, 8)
        .frame(minHeight: 54)
    }

    private func title(_ mode: CookieBannerMode) -> String {
        switch mode {
        case .off: String(localized: "onboarding.privacy.cookies.off")
        case .decline: String(localized: "onboarding.privacy.cookies.decline")
        case .accept: String(localized: "onboarding.privacy.cookies.accept")
        }
    }
}

/// A page full of ads, as a glass card: a sale banner, a sponsored product,
/// a video ad and an app banner stuck to the bottom. One after the other
/// they fold away and the blocked count goes up. With "Block ads" off they
/// stay.
/// How wide the ads and tidy-tabs demos stand on screen, so both pages
/// look alike.
let onboardingDemoWidth: CGFloat = 316

struct AdBlockDemo: View {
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
            let width = min(geo.size.width - 40, onboardingDemoWidth) / scale
            let inner = width - 36
            ZStack(alignment: .bottom) {
                VStack(alignment: .leading, spacing: 10) {
                    saleBanner.folded(shown >= 2, height: 54)
                    Text(verbatim: "Chasing the northern lights")
                        .font(.system(size: 19, weight: .bold, design: .serif))
                    MockTextLines(widths: Self.lines([0.96, 0.88, 0.93], inner), height: 7)
                    productAd.folded(shown >= 3, height: 62)
                    MockTextLines(widths: Self.lines([0.94, 0.85], inner), height: 7)
                    videoAd.folded(shown >= 4, height: 64)
                    MockTextLines(widths: Self.lines([0.91, 0.96, 0.7, 0.93, 0.84], inner), height: 7)
                    Text(verbatim: "When to go")
                        .font(.system(size: 15, weight: .bold, design: .serif))
                    MockTextLines(widths: Self.lines([0.94, 0.88, 0.96, 0.78, 0.92, 0.85, 0.67], inner), height: 7)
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
