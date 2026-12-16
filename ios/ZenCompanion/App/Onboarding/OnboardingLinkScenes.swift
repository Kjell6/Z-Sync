import SwiftUI

/// The three links of `DefaultBrowserDemo`: the app each one is tapped in and
/// the website it leads to.
enum LinkSample: CaseIterable {
    case messages, mail, notes

    var domain: String {
        switch self {
        case .messages: "aurora-guide.com"
        case .mail: "cafe-tati.com"
        case .notes: "bike-repair.org"
        }
    }

    /// On the link, in the app's screen.
    var fingertip: CGPoint {
        switch self {
        case .messages: CGPoint(x: 176, y: 282)
        case .mail: CGPoint(x: 126, y: 351)
        case .notes: CGPoint(x: 170, y: 311)
        }
    }

    @ViewBuilder
    var page: some View {
        switch self {
        case .messages: AuroraGuidePage()
        case .mail: CafePage()
        case .notes: BikeRepairPage()
        }
    }
}

// MARK: - The apps

/// Messages, Mail or Notes, hinted at the way they look on the iPhone.
/// Drawn here, with no one's app icon or logo.
struct LinkAppScreen: View {
    let sample: LinkSample
    /// The finger is on the link.
    let pressed: Bool
    @Environment(\.colorScheme) private var scheme

    private static let blue = Color(red: 0.04, green: 0.52, blue: 1)
    private static let yellow = Color(red: 0.89, green: 0.67, blue: 0)

    private var background: Color { scheme == .dark ? Color(white: 0.07) : .white }
    private var ink: Color { scheme == .dark ? .white : Color(white: 0.07) }
    private var soft: Color { ink.opacity(0.55) }
    /// Received bubbles and other quiet fills.
    private var fill: Color { scheme == .dark ? Color(white: 0.17) : Color(red: 0.914, green: 0.914, blue: 0.922) }

    var body: some View {
        ZStack(alignment: .topLeading) {
            background
            switch sample {
            case .messages: messages
            case .mail: mail
            case .notes: notes
            }
        }
        .foregroundStyle(ink)
        .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .topLeading)
    }

    private func at<Content: View>(_ x: CGFloat, _ y: CGFloat, @ViewBuilder _ content: () -> Content) -> some View {
        content().fixedSize().offset(x: x, y: y)
    }

    /// The round buttons at the top.
    private func bar(trailing: String) -> some View {
        HStack {
            round("chevron.left")
            Spacer()
            round(trailing)
        }
        .padding(.horizontal, 20)
        .padding(.top, 22)
        .frame(width: MockScreenSize.width)
    }

    private func round(_ symbol: String) -> some View {
        Image(systemName: symbol)
            .font(.system(size: 18, weight: .medium))
            .frame(width: 44, height: 44)
            .background(scheme == .dark ? Color(white: 0.17) : .white, in: Circle())
            .shadow(color: .black.opacity(0.1), radius: 8, y: 2)
    }

    private func avatar(_ letter: String, size: CGFloat, _ colors: [Color]) -> some View {
        Text(verbatim: letter)
            .font(.system(size: size * 0.44, weight: .semibold, design: .rounded))
            .foregroundStyle(.white)
            .frame(width: size, height: size)
            .background(LinearGradient(colors: colors, startPoint: .top, endPoint: .bottom), in: Circle())
    }

    private func toolbar(_ symbols: [String], tint: Color) -> some View {
        HStack {
            ForEach(Array(symbols.enumerated()), id: \.offset) { index, symbol in
                if index > 0 { Spacer() }
                Image(systemName: symbol).font(.system(size: 22))
            }
        }
        .foregroundStyle(tint)
        .frame(width: MockScreenSize.width - 64, height: 30)
        .offset(x: 32, y: MockScreenSize.height - 62)
    }

    private func link(_ text: String, tint: Color) -> some View {
        Text(verbatim: text)
            .font(.system(size: 20))
            .underline()
            .foregroundStyle(tint)
            .padding(.horizontal, 6)
            .padding(.vertical, 4)
            .background(tint.opacity(pressed ? 0.2 : 0), in: RoundedRectangle(cornerRadius: 8, style: .continuous))
    }

    // MARK: Messages

    @ViewBuilder
    private var messages: some View {
        bar(trailing: "video")
        VStack(spacing: 4) {
            avatar("M", size: 54, [Color(red: 0.73, green: 0.64, blue: 0.89), Color(red: 0.52, green: 0.40, blue: 0.77)])
            Text(verbatim: "Mia").font(.system(size: 14, weight: .semibold))
        }
        .padding(.top, 18)
        .frame(width: MockScreenSize.width)
        at(18, 122) { bubble("We have to go here!", ink: ink, fill: fill) }
        preview.offset(x: 18, y: 174)
        bubble("Yes! When?", ink: .white, fill: Self.blue)
            .frame(width: MockScreenSize.width - 36, alignment: .trailing)
            .offset(x: 18, y: 392)
        HStack(spacing: 10) {
            Image(systemName: "plus")
                .font(.system(size: 18, weight: .medium))
                .foregroundStyle(soft)
                .frame(width: 42, height: 42)
                .background(fill, in: Circle())
            Text(verbatim: "Message")
                .font(.system(size: 17))
                .foregroundStyle(soft)
                .padding(.horizontal, 16)
                .frame(maxWidth: .infinity, minHeight: 42, alignment: .leading)
                .overlay(Capsule().strokeBorder(ink.opacity(0.16), lineWidth: 1.5))
        }
        .frame(width: MockScreenSize.width - 36)
        .offset(x: 18, y: MockScreenSize.height - 68)
    }

    /// The link as a preview: the page's picture over its title.
    private var preview: some View {
        VStack(alignment: .leading, spacing: 0) {
            MockPhoto(name: "OnboardingAurora", width: 272, height: 140, alignment: .center)
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: "Chasing the northern lights").font(.system(size: 16, weight: .semibold))
                Text(verbatim: LinkSample.messages.domain).font(.system(size: 14)).foregroundStyle(soft)
            }
            .padding(.horizontal, 15)
            .padding(.vertical, 11)
        }
        .frame(width: 272, alignment: .leading)
        .background(fill)
        .overlay(Color.black.opacity(pressed ? 0.16 : 0))
        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private func bubble(_ text: String, ink: Color, fill: Color) -> some View {
        Text(verbatim: text)
            .font(.system(size: 18))
            .foregroundStyle(ink)
            .padding(.horizontal, 16)
            .frame(height: 43)
            .background(fill, in: Capsule())
    }

    // MARK: Mail

    @ViewBuilder
    private var mail: some View {
        bar(trailing: "ellipsis")
        HStack(spacing: 12) {
            avatar("C", size: 46, [Color(red: 0.88, green: 0.66, blue: 0.45), Color(red: 0.60, green: 0.38, blue: 0.25)])
            VStack(alignment: .leading, spacing: 1) {
                Text(verbatim: "Café Tati").font(.system(size: 18, weight: .semibold))
                Text(verbatim: "To: Anna").font(.system(size: 15)).foregroundStyle(soft)
            }
            Spacer()
            Text(verbatim: "9:41").font(.system(size: 15)).foregroundStyle(soft)
        }
        .frame(width: MockScreenSize.width - 48)
        .offset(x: 24, y: 92)
        Rectangle().fill(ink.opacity(0.12))
            .frame(width: MockScreenSize.width - 48, height: 1)
            .offset(x: 24, y: 156)
        at(24, 178) { Text(verbatim: "Your table is booked").font(.system(size: 26, weight: .bold)) }
        at(24, 226) {
            Text(verbatim: "Hi Anna,\nsee you on Friday at 8 pm.\nHave a look at the menu before you come:")
                .font(.system(size: 18))
                .lineSpacing(5)
        }
        at(18, 334) { link("cafe-tati.com/menu", tint: Self.blue) }
        MockTextLines(widths: [330, 300, 180], height: 11).offset(x: 24, y: 392)
        toolbar(["trash", "folder", "arrowshape.turn.up.left", "square.and.pencil"], tint: Self.blue)
    }

    // MARK: Notes

    @ViewBuilder
    private var notes: some View {
        bar(trailing: "square.and.arrow.up")
        at(26, 92) { Text(verbatim: "Saturday").font(.system(size: 32, weight: .bold)) }
        todo("Buy coffee", done: true).offset(x: 26, y: 152)
        todo("Call Grandma", done: true).offset(x: 26, y: 200)
        todo("Fix the bike", done: false).offset(x: 26, y: 248)
        at(59, 294) { link("bike-repair.org/chain", tint: Self.yellow) }
        MockTextLines(widths: [320, 240], height: 11).offset(x: 26, y: 358)
        toolbar(["checklist", "paperclip", "pencil.tip.crop.circle", "square.and.pencil"], tint: Self.yellow)
    }

    private func todo(_ text: String, done: Bool) -> some View {
        HStack(spacing: 13) {
            Image(systemName: done ? "checkmark.circle.fill" : "circle")
                .font(.system(size: 25))
                .foregroundStyle(done ? Self.yellow : ink.opacity(0.3))
                .frame(width: 26)
            Text(verbatim: text)
                .font(.system(size: 20))
                .foregroundStyle(done ? soft : ink)
        }
        .fixedSize()
    }
}

// MARK: - The websites

/// A photo filling its frame.
private struct MockPhoto: View {
    let name: String
    let width: CGFloat
    let height: CGFloat
    var alignment: Alignment = .center

    var body: some View {
        Image(decorative: name)
            .resizable()
            .interpolation(.high)
            .scaledToFill()
            .frame(width: width, height: height, alignment: alignment)
            .clipped()
    }
}

private extension View {
    /// A web page: its own colors, whatever the system's mode.
    func webPage(ink: Color, background: Color) -> some View {
        foregroundStyle(ink)
            .frame(width: MockScreenSize.width, height: MockScreenSize.height, alignment: .top)
            .background(background)
            .environment(\.colorScheme, .light)
    }
}

private struct MenuGlyph: View {
    var body: some View {
        VStack(spacing: 7) {
            Capsule().frame(width: 22, height: 2.5)
            Capsule().frame(width: 22, height: 2.5)
        }
    }
}

/// A travel magazine: the headline on a full-width photo.
private struct AuroraGuidePage: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            MockPhoto(name: "OnboardingAurora", width: MockScreenSize.width, height: 330, alignment: .bottom)
                .overlay {
                    LinearGradient(
                        stops: [
                            .init(color: .black.opacity(0.4), location: 0),
                            .init(color: .clear, location: 0.3),
                            .init(color: .clear, location: 0.45),
                            .init(color: .black.opacity(0.7), location: 1),
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
                .overlay(alignment: .top) {
                    HStack {
                        Text(verbatim: "Aurora Guide").font(.system(size: 18, weight: .bold, design: .rounded))
                        Spacer()
                        MenuGlyph()
                    }
                    .padding(.horizontal, 26)
                    .padding(.top, 26)
                }
                .overlay(alignment: .bottomLeading) {
                    Text(verbatim: "Chasing the\nnorthern lights")
                        .font(.system(size: 37, weight: .bold, design: .serif))
                        .padding(.horizontal, 26)
                        .padding(.bottom, 20)
                }
                .foregroundStyle(.white)
            VStack(alignment: .leading, spacing: 18) {
                Text(verbatim: "Clear skies, no moon and a warm jacket: where to wait for them in Iceland.")
                    .font(.system(size: 20, design: .serif))
                    .lineSpacing(5)
                    .fixedSize(horizontal: false, vertical: true)
                MockTextLines(widths: [346, 330, 342, 220, 340, 300], height: 10)
            }
            .padding(.horizontal, 26)
        }
        .webPage(ink: Color(white: 0.13), background: .white)
    }
}

/// A small café: its name, its picture and the menu.
private struct CafePage: View {
    private static let menu = [
        ("Pastel de nata", "1.80"), ("Galão", "2.20"), ("Orange cake", "3.50"), ("Toast", "2.80"),
    ]
    private static let accent = Color(red: 0.71, green: 0.40, blue: 0.18)

    var body: some View {
        VStack(spacing: 0) {
            Text(verbatim: "Café Tati")
                .font(.system(size: 37, weight: .bold, design: .serif))
                .italic()
                .padding(.top, 24)
            HStack(spacing: 30) {
                Text(verbatim: "Menu")
                    .overlay(alignment: .bottom) {
                        Capsule().fill(Self.accent).frame(height: 2.5).offset(y: 5)
                    }
                Text(verbatim: "About")
                Text(verbatim: "Visit")
            }
            .font(.system(size: 16, weight: .semibold))
            .padding(.top, 10)
            MockPhoto(name: "OnboardingCafe", width: MockScreenSize.width - 36, height: 204)
                .clipShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
                .padding(.top, 22)
            VStack(spacing: 13) {
                ForEach(Self.menu, id: \.0) { dish, price in
                    HStack(alignment: .firstTextBaseline, spacing: 9) {
                        Text(verbatim: dish)
                        Line()
                            .stroke(Self.accent.opacity(0.5), style: StrokeStyle(lineWidth: 2, lineCap: .round, dash: [0.1, 5]))
                            .frame(height: 2)
                        Text(verbatim: price)
                    }
                }
            }
            .font(.system(size: 21, weight: .semibold, design: .serif))
            .padding(.horizontal, 28)
            .padding(.top, 22)
        }
        .webPage(ink: Color(red: 0.26, green: 0.16, blue: 0.10), background: Color(red: 0.984, green: 0.957, blue: 0.91))
    }

    private struct Line: Shape {
        func path(in rect: CGRect) -> Path {
            Path { path in
                path.move(to: CGPoint(x: rect.minX, y: rect.midY))
                path.addLine(to: CGPoint(x: rect.maxX, y: rect.midY))
            }
        }
    }
}

/// A how-to site: bold and loud, with the steps as tabs.
private struct BikeRepairPage: View {
    private static let red = Color(red: 0.93, green: 0.27, blue: 0.22)

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 0) {
                Text(verbatim: "BIKE")
                Text(verbatim: "REPAIR").foregroundStyle(Color(red: 1, green: 0.38, blue: 0.32))
                Spacer()
                MenuGlyph()
            }
            .font(.system(size: 20, weight: .heavy))
            .foregroundStyle(.white)
            .padding(.horizontal, 24)
            .frame(height: 66)
            .background(Color(white: 0.08))
            MockPhoto(name: "OnboardingBike", width: MockScreenSize.width, height: 214)
            VStack(alignment: .leading, spacing: 16) {
                Text(verbatim: "Fix a chain\nin ten minutes")
                    .font(.system(size: 33, weight: .heavy))
                    .tracking(-0.6)
                HStack(spacing: 8) {
                    step("1 Clean", selected: true)
                    step("2 Open", selected: false)
                    step("3 Swap", selected: false)
                }
                MockTextLines(widths: [346, 330, 342, 220, 340], height: 10)
            }
            .padding(.horizontal, 24)
            .padding(.top, 20)
        }
        .webPage(ink: Color(white: 0.08), background: .white)
    }

    private func step(_ text: String, selected: Bool) -> some View {
        Text(verbatim: text)
            .font(.system(size: 16, weight: .bold))
            .foregroundStyle(selected ? .white : Color(white: 0.08))
            .padding(.horizontal, 16)
            .frame(height: 38)
            .background(selected ? Self.red : Color(white: 0.94), in: Capsule())
    }
}
