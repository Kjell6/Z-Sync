import SwiftUI

/// What being the default browser means, in one picture: a link leaves a
/// message, flies into the app's icon, and the page grows out of it.
struct DefaultBrowserDemo: View {
    private enum Phase { case message, lifted, landed, open }

    @State private var phase: Phase = .message
    /// The icon gives a little when the link lands in it.
    @State private var bumped = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let size = CGSize(width: 330, height: 400)
    private static let iconCenter = CGPoint(x: 56, y: 262)
    private static let linkCenter = CGPoint(x: 98, y: 87)
    private static let pageSize = CGSize(width: 208, height: 216)
    /// The icon's middle, seen from the page.
    private static let pageOrigin = UnitPoint(
        x: (iconCenter.x - (size.width - pageSize.width)) / pageSize.width,
        y: (iconCenter.y - (size.height - pageSize.height)) / pageSize.height
    )
    /// The app icon's green.
    private static let green = Color(red: 0x26 / 255, green: 0x45 / 255, blue: 0x40 / 255)

    var body: some View {
        OnboardingFitScaled(size: Self.size) {
            ZStack(alignment: .topLeading) {
                message
                    .frame(width: 286)
                // Both under the icon: the page is scaled about its middle and comes
                // out of it, the link goes into it.
                page
                    .frame(width: Self.pageSize.width, height: Self.pageSize.height)
                    .scaleEffect(phase == .open ? 1 : 0.2, anchor: Self.pageOrigin)
                    .opacity(phase == .open ? 1 : 0)
                    .offset(x: Self.size.width - Self.pageSize.width, y: Self.size.height - Self.pageSize.height)
                link
                    .scaleEffect(phase == .landed || phase == .open ? 0.3 : 1)
                    .opacity(phase == .lifted || phase == .landed ? 1 : 0)
                    .position(phase == .landed || phase == .open ? Self.iconCenter : Self.linkCenter)
                ZenMark(scheme: scheme, size: 84)
                    .shadow(color: .black.opacity(0.16), radius: 12, y: 6)
                    .scaleEffect(bumped ? 1.14 : 1)
                    .position(Self.iconCenter)
            }
            .frame(width: Self.size.width, height: Self.size.height, alignment: .topLeading)
        }
        .padding(.horizontal, 24)
        .task { await play() }
    }

    private func play() async {
        if reduceMotion {
            phase = .open
            return
        }
        do {
            while true {
                try await Task.sleep(for: .seconds(0.9))
                withAnimation(.easeOut(duration: 0.25)) { phase = .lifted }
                try await Task.sleep(for: .seconds(0.5))
                withAnimation(.spring(response: 0.6, dampingFraction: 0.9)) { phase = .landed }
                try await Task.sleep(for: .seconds(0.35))
                withAnimation(.spring(response: 0.22, dampingFraction: 0.6)) { bumped = true }
                try await Task.sleep(for: .seconds(0.16))
                withAnimation(.spring(response: 0.35, dampingFraction: 0.6)) { bumped = false }
                withAnimation(.spring(response: 0.5, dampingFraction: 0.82)) { phase = .open }
                try await Task.sleep(for: .seconds(2.8))
                withAnimation(.easeInOut(duration: 0.35)) { phase = .message }
                try await Task.sleep(for: .seconds(0.4))
            }
        } catch {}
    }

    private var message: some View {
        let ink = Palette.ink(scheme)
        return VStack(alignment: .leading, spacing: 10) {
            Text("onboarding.default.messages")
                .font(.system(size: 14, weight: .bold, design: .rounded))
                .foregroundStyle(ink.opacity(0.45))
            VStack(alignment: .leading, spacing: 4) {
                Text(verbatim: "We have to go here!")
                Text(verbatim: "aurora-guide.com")
                    .underline()
            }
            .foregroundStyle(ink)
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .background(ink.opacity(0.08), in: bubble(tail: .bottomLeading))
            Text(verbatim: "Booking flights now")
                .foregroundStyle(Palette.onInk(scheme))
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(ink, in: bubble(tail: .bottomTrailing))
                .frame(maxWidth: .infinity, alignment: .trailing)
        }
        .font(.system(size: 16, weight: .semibold, design: .rounded))
        .lineLimit(1)
        .padding(16)
        .onboardingGlass(onboardingCardShape)
    }

    private func bubble(tail: UnitPoint) -> UnevenRoundedRectangle {
        UnevenRoundedRectangle(
            topLeadingRadius: 18,
            bottomLeadingRadius: tail == .bottomLeading ? 6 : 18,
            bottomTrailingRadius: tail == .bottomTrailing ? 6 : 18,
            topTrailingRadius: 18,
            style: .continuous
        )
    }

    private var link: some View {
        Text(verbatim: "aurora-guide.com")
            .font(.system(size: 16, weight: .semibold, design: .rounded))
            .foregroundStyle(.white)
            .padding(.horizontal, 14)
            .frame(height: 36)
            .background(Self.green, in: Capsule())
            .shadow(color: .black.opacity(0.18), radius: 10, y: 4)
            .fixedSize()
    }

    /// The article the link led to, the top of it.
    private var page: some View {
        let scale = Self.pageSize.width / MockScreenSize.width
        return AuroraArticle()
            .scaleEffect(scale, anchor: .topLeading)
            .frame(width: Self.pageSize.width, height: Self.pageSize.height, alignment: .topLeading)
            .clipShape(onboardingCardShape)
            .shadow(color: .black.opacity(0.18), radius: 18, y: 8)
    }
}
