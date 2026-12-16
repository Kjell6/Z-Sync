import SwiftUI

private struct OnboardingDisclaimerKey: EnvironmentKey {
    static let defaultValue = false
}

extension EnvironmentValues {
    /// The page talks about Zen: its text ends with the disclaimer.
    var onboardingDisclaimer: Bool {
        get { self[OnboardingDisclaimerKey.self] }
        set { self[OnboardingDisclaimerKey.self] = newValue }
    }
}

/// Everything hangs at the bottom. With a picture: picture, headline,
/// controls. Without one: free space, headline, choices. Sideways, the
/// picture goes left and the text and choices scroll on the right. Where large
/// type or a small screen leaves no room, the whole page scrolls.
struct OnboardingPage<Art: View, Controls: View>: View {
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
                        // A picture of the app: its drawn buttons are not for VoiceOver.
                        .accessibilityHidden(true)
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
            ViewThatFits(in: .vertical) {
                upright(scrolls: false)
                ScrollView {
                    upright(scrolls: true).padding(.bottom, 12)
                }
                .scrollBounceBehavior(.basedOnSize)
            }
        }
    }

    /// The picture gets what the text leaves free, down to a strip; on a page
    /// that scrolls it has a fixed height.
    private func upright(scrolls: Bool) -> some View {
        VStack(spacing: 0) {
            if let art {
                art
                    .frame(maxWidth: .infinity)
                    .frame(idealHeight: scrolls ? 200 : 60, maxHeight: scrolls ? 200 : .infinity)
                    // A picture of the app: its drawn buttons are not for VoiceOver.
                    .accessibilityHidden(true)
                heading.padding(.top, 36)
            } else {
                Spacer(minLength: 0)
                heading
            }
            if let controls { controls.padding(.top, 22) }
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
                Text("onboarding.zen.disclaimer")
                    .zenFont(14, weight: .semibold, design: .rounded)
                    .foregroundStyle(ink.opacity(0.7))
            }
        }
        .multilineTextAlignment(.leading)
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 24)
    }
}

extension OnboardingPage where Controls == EmptyView {
    /// Picture, then headline.
    init(title: LocalizedStringKey, subtitle: LocalizedStringKey?, @ViewBuilder art: () -> Art) {
        self.init(title: title, subtitle: subtitle, art: art(), controls: nil)
    }
}

extension OnboardingPage where Art == EmptyView {
    /// Headline, then the choices.
    init(choicesTitle title: LocalizedStringKey, subtitle: LocalizedStringKey?, @ViewBuilder controls: () -> Controls) {
        self.init(title: title, subtitle: subtitle, art: nil, controls: controls())
    }
}

extension OnboardingPage {
    /// Picture, headline, choices.
    init(title: LocalizedStringKey, subtitle: LocalizedStringKey?, @ViewBuilder art: () -> Art, @ViewBuilder controls: () -> Controls) {
        self.init(title: title, subtitle: subtitle, art: art(), controls: controls())
    }
}

/// The tab switcher's Nebelwald fog, turned up: the same greens and the same
/// grain, but strong enough to see, and drifting slowly. It also gives the
/// glass on top something to bend.
struct OnboardingBackdrop: View {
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

extension View {
    /// One Liquid Glass element of the onboarding: regular glass on the given
    /// shape, with a soft lift. Nothing drawn inside it.
    @ViewBuilder
    func onboardingGlass<S: Shape>(_ shape: S, interactive: Bool = false) -> some View {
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

/// The second choice under the main button: its name alone.
struct OnboardingSecondaryButton: View {
    let title: LocalizedStringKey
    let action: () -> Void
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        Button(action: action) {
            Text(title)
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.65))
                .frame(maxWidth: .infinity, minHeight: 48)
                .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
    }
}

let onboardingCardShape = RoundedRectangle(cornerRadius: 26, style: .continuous)

/// A choice that is its own glass element: icon, title, one line under it,
/// check on the right.
struct OnboardingChoiceCard<Icon: View>: View {
    let title: String
    /// The line under the title; nil for a title-only card.
    let detail: String?
    let selected: Bool
    var height: CGFloat = 68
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
                    if let detail {
                        Text(verbatim: detail)
                            .zenFont(14, design: .rounded)
                            .foregroundStyle(ink.opacity(0.55))
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }
                Spacer(minLength: 8)
                OnboardingCheckMark(on: selected)
                    .accessibilityHidden(true)
            }
            .padding(.leading, 14)
            .padding(.trailing, 18)
            .frame(maxWidth: .infinity, minHeight: height)
            .contentShape(onboardingCardShape)
            .onboardingGlass(onboardingCardShape, interactive: true)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct OnboardingCheckMark: View {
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

func onboardingAsset(_ name: String, size: CGFloat, radius: CGFloat? = nil) -> some View {
    Image(name)
        .resizable()
        .interpolation(.high)
        .scaledToFill()
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: radius ?? size * 0.22, style: .continuous))
}

/// Lays a view out at its design size and scales it into the space it gets,
/// the way `SearchLayerPreview` shows the real search layer smaller.
struct OnboardingFitScaled<Content: View>: View {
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
