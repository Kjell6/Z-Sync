import SwiftUI

/// What being the default browser means, in one picture: a friend sends a
/// link, a tap on its preview, and the preview grows into the page, open in
/// Tara.
struct DefaultBrowserDemo: View {
    /// The preview card has grown into the page.
    @State private var opened = false
    /// The browser's bars are in. They follow the page a moment later.
    @State private var barsShown = false
    @State private var captionShown = true
    @State private var pressed = false
    @State private var fingerShown = false
    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    /// The link's preview in the chat.
    private static let card = CGRect(x: 18, y: 180, width: 270, height: 196)
    private static let cardScale = card.width / MockScreenSize.width
    /// The article's picture is the preview's too, at the card's scale.
    private static let cardPictureHeight = AuroraArticle.pictureHeight * cardScale
    private static let fingertip = CGPoint(x: 196, y: 316)

    private var colors: ChatColors { ChatColors(scheme) }

    var body: some View {
        MockScreen {
            ZStack(alignment: .topLeading) {
                chat
                page
                BrowserChromeMock(domains: ["aurora-guide.com"], pageCount: 1)
                    .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .bottom)
                    .offset(y: barsShown ? 0 : 150)
                    .opacity(barsShown ? 1 : 0)
                MockFingertip(color: scheme == .dark ? .white : .black)
                    .scaleEffect(pressed ? 1 : 1.4)
                    .opacity(fingerShown ? 1 : 0)
                    .position(Self.fingertip)
            }
        }
        .padding(.horizontal, 24)
        .task(id: reduceMotion) { await play() }
    }

    private func play() async {
        // The setting may change in the middle of a round: start clean.
        opened = reduceMotion
        barsShown = reduceMotion
        captionShown = !reduceMotion
        pressed = false
        fingerShown = false
        if reduceMotion { return }
        do {
            while true {
                try await Task.sleep(for: .seconds(1.1))
                withAnimation(.easeOut(duration: 0.2)) { fingerShown = true }
                withAnimation(.easeOut(duration: 0.28)) { pressed = true }
                try await Task.sleep(for: .seconds(0.34))
                withAnimation(.easeIn(duration: 0.18)) { fingerShown = false }
                withAnimation(.easeOut(duration: 0.18)) { captionShown = false }
                withAnimation(.spring(response: 0.55, dampingFraction: 0.88)) {
                    opened = true
                    pressed = false
                }
                try await Task.sleep(for: .seconds(0.3))
                withAnimation(.spring(response: 0.5, dampingFraction: 0.85)) { barsShown = true }
                try await Task.sleep(for: .seconds(3))
                withAnimation(.easeIn(duration: 0.22)) { barsShown = false }
                withAnimation(.spring(response: 0.5, dampingFraction: 0.95)) { opened = false }
                withAnimation(.easeIn(duration: 0.2).delay(0.22)) { captionShown = true }
                try await Task.sleep(for: .seconds(0.8))
            }
        } catch {}
    }

    /// The article inside the preview's frame, under the preview's caption.
    private var page: some View {
        let screen = MockScreenSize.screen
        let size = opened ? screen : Self.card.size
        let shape = RoundedRectangle(cornerRadius: opened ? 0 : 24, style: .continuous)
        return AuroraArticle()
            .overlay(alignment: .topLeading) {
                caption
                    .frame(width: Self.card.width, height: Self.card.height - Self.cardPictureHeight, alignment: .leading)
                    .background(colors.incoming)
                    .scaleEffect(1 / Self.cardScale, anchor: .topLeading)
                    .offset(y: AuroraArticle.pictureHeight)
                    .opacity(captionShown ? 1 : 0)
            }
            // Fades as one picture: the caption covers the article's text.
            .compositingGroup()
            .scaleEffect(opened ? 1 : Self.cardScale, anchor: .topLeading)
            .frame(width: size.width, height: size.height, alignment: .topLeading)
            .clipShape(shape)
            .shadow(color: .black.opacity(opened ? 0.22 : 0.08), radius: opened ? 24 : 6, y: 4)
            .scaleEffect(pressed ? 0.96 : 1)
            .offset(x: opened ? 0 : Self.card.minX, y: opened ? 0 : Self.card.minY)
    }

    private var caption: some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(verbatim: "Chasing the northern lights")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(colors.ink)
            Text(verbatim: "aurora-guide.com")
                .font(.system(size: 14))
                .foregroundStyle(colors.ink.opacity(0.6))
        }
        .lineLimit(1)
        .padding(.horizontal, 14)
    }

    // MARK: The chat

    private var chat: some View {
        ZStack(alignment: .topLeading) {
            colors.background
            VStack(spacing: 5) {
                Text(verbatim: "M")
                    .font(.system(size: 22, weight: .semibold, design: .rounded))
                    .foregroundStyle(.white)
                    .frame(width: 46, height: 46)
                    .background(Color(red: 0.55, green: 0.68, blue: 0.62), in: Circle())
                Text(verbatim: "Mia")
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(colors.ink)
            }
            .padding(.top, 8)
            .frame(width: MockScreenSize.width, height: 104)
            .background(colors.header)
            bubble("We have to go here!", ink: colors.ink, fill: colors.incoming)
                .offset(x: Self.card.minX, y: 124)
            bubble("Booking flights now", ink: .white, fill: colors.outgoing)
                .frame(width: MockScreenSize.width - 2 * Self.card.minX, alignment: .trailing)
                .offset(x: Self.card.minX, y: 392)
            Text(verbatim: "Message")
                .font(.system(size: 17))
                .foregroundStyle(colors.ink.opacity(0.45))
                .padding(.horizontal, 18)
                .frame(width: MockScreenSize.width - 36, height: 46, alignment: .leading)
                .background(colors.header, in: Capsule())
                .offset(x: 18, y: MockScreenSize.height - 72)
        }
        .frame(width: MockScreenSize.width, height: MockScreenSize.height)
    }

    private func bubble(_ text: String, ink: Color, fill: Color) -> some View {
        Text(verbatim: text)
            .font(.system(size: 17))
            .foregroundStyle(ink)
            .lineLimit(1)
            .padding(.horizontal, 16)
            .frame(height: 44)
            .background(fill, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private struct ChatColors {
        let background, header, incoming, outgoing, ink: Color

        init(_ scheme: ColorScheme) {
            let dark = scheme == .dark
            background = dark ? Color(red: 0.06, green: 0.08, blue: 0.08) : .white
            header = dark ? Color(red: 0.11, green: 0.14, blue: 0.13) : Color(red: 0.95, green: 0.96, blue: 0.955)
            incoming = dark ? Color(red: 0.17, green: 0.20, blue: 0.19) : Color(red: 0.905, green: 0.92, blue: 0.912)
            // The app icon's green, lifted in the dark.
            outgoing = dark ? Color(red: 0.24, green: 0.42, blue: 0.38) : Color(red: 0.15, green: 0.27, blue: 0.25)
            ink = dark ? Color(white: 0.94) : Color(white: 0.1)
        }
    }
}

extension View {
    /// Runs `perform` with the system's new answer once the reader is back
    /// from its Default Apps page. `away` is set when they leave for it.
    func onReturnFromDefaultBrowserSettings(away: Binding<Bool>, perform: @escaping (Bool) -> Void) -> some View {
        modifier(DefaultBrowserReturn(away: away, perform: perform))
    }
}

private struct DefaultBrowserReturn: ViewModifier {
    @Binding var away: Bool
    let perform: (Bool) -> Void
    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content.onChange(of: scenePhase) { _, phase in
            guard phase == .active, away else { return }
            away = false
            perform(DefaultBrowser().refresh())
        }
    }
}
