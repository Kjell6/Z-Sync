import StoreKit
import SwiftUI

/// The Support subpage under Settings: one screen, no cards and no section
/// headings. The title and a short note on top, the thank-you app icons as a
/// carousel to swipe through, and the tips as glass tiles at the bottom.
/// It fits the screen on a phone; only large text sizes make it scroll.
struct SupporterPage: View {
    let scheme: ColorScheme

    @State private var store = SupporterStore.shared
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// The icon in the middle of the carousel; the button at the bottom acts on it.
    /// Set before the first frame: the carousel stacks its icons around this
    /// one, and a later change would leave them drawn in the wrong order
    /// until the first scroll.
    @State private var selectedIconID: String?

    init(scheme: ColorScheme) {
        self.scheme = scheme
        let store = SupporterStore.shared
        _selectedIconID = State(initialValue: (AppIconChoice.all.first { store.isCurrent($0) } ?? AppIconChoice.standard).id)
    }

    private var selectedIcon: AppIconChoice {
        AppIconChoice.all.first { $0.id == selectedIconID } ?? AppIconChoice.standard
    }

    var body: some View {
        GeometryReader { geometry in
            ScrollView {
                VStack(spacing: 0) {
                    header
                        .padding(.horizontal, 24)

                    Spacer(minLength: 16)

                    IconCarousel(store: store, scheme: scheme, selectedID: $selectedIconID)

                    Spacer(minLength: 20)

                    tips
                        .padding(.horizontal, 20)

                    useIconButton
                        .padding(.top, 20)
                        .padding(.horizontal, 20)
                }
                .frame(maxWidth: 600)
                .frame(maxWidth: .infinity)
                .padding(.top, 4)
                .padding(.bottom, 12)
                .frame(minHeight: geometry.size.height)
            }
            .scrollBounceBehavior(.basedOnSize)
        }
        .background(Palette.groupedBackground(scheme).ignoresSafeArea())
        // The page's own title stands large in the content instead.
        .navigationTitle(Text(""))
        .navigationBarTitleDisplayMode(.inline)
        .task { await store.loadProducts() }
    }

    // MARK: Use icon

    /// Acts on the icon in the middle of the carousel. Swiping alone changes
    /// nothing; this button sets the icon.
    private var useIconButton: some View {
        let isCurrent = store.isCurrent(selectedIcon)
        let isLocked = store.isLocked(selectedIcon)
        return Button {
            Task { await store.choose(selectedIcon) }
        } label: {
            HStack(spacing: 8) {
                if isLocked {
                    Image(systemName: "lock.fill")
                } else if isCurrent {
                    Image(systemName: "checkmark")
                }
                Text(isLocked ? "Locked" : (isCurrent ? "In Use" : "Use This Icon"))
            }
            .zenFont(16, weight: .semibold, design: .rounded)
            .foregroundStyle(isCurrent || isLocked ? Palette.ink(scheme).opacity(0.7) : Palette.onAccent(scheme))
            .frame(maxWidth: .infinity, minHeight: 52)
            .background(isCurrent || isLocked ? Palette.lift(scheme) : Palette.accent(scheme), in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(PressedButtonStyle())
        .disabled(isCurrent || isLocked || store.isChangingIcon)
        .frame(maxWidth: 420)
    }

    // MARK: Header

    private var header: some View {
        VStack(spacing: 10) {
            Text(store.isSupporter ? "Thank you!" : "Support \(AppBrand.name)")
                .zenFont(30, weight: .bold, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
                .accessibilityAddTraits(.isHeader)

            Text(detail)
                .zenFont(15.5, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                .lineSpacing(2)
                .fixedSize(horizontal: false, vertical: true)
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
    }

    /// Once the icons are unlocked the page keeps thanking, on every visit.
    private var detail: String {
        if store.isSupporter {
            return "Your support really means a lot. The extra app icons are yours now."
        }
        return "A tip unlocks no features, but it helps me keep developing \(AppBrand.name). As a thank-you, everyone who tips, whatever the amount, gets these extra app icons."
    }

    // MARK: Tips

    private var tips: some View {
        VStack(spacing: 10) {
            switch store.loadState {
            case .loading:
                ProgressView()
                    .frame(maxWidth: .infinity, minHeight: 160)
            case .ready where !store.canMakePayments:
                Text("Purchases are turned off on this device.")
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity, minHeight: 120)
            case .ready:
                tipGrid(store.tips.map { TipOption(product: $0) })
            case .unavailable:
                #if DEBUG
                tipGrid(TipOption.debugPreview)
                #else
                VStack(spacing: 8) {
                    Text("Tips can't be loaded right now.")
                        .zenFont(15, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.7))
                    Button("Try Again") {
                        Task { await store.loadProducts() }
                    }
                    .zenFont(15, weight: .semibold, design: .rounded)
                    .foregroundStyle(Palette.accent(scheme))
                }
                .frame(maxWidth: .infinity, minHeight: 160)
                #endif
            }

            if store.isAwaitingApproval && !store.isSupporter {
                Text("Your tip is waiting for approval. The icons unlock once it's approved.")
                    .zenFont(13, design: .rounded)
                    .foregroundStyle(.orange)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }

            if let notice = store.notice {
                Text(noticeText(notice))
                    .zenFont(13, design: .rounded)
                    .foregroundStyle(.orange)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }

            HStack(spacing: 6) {
                Text("No subscription, just a one-off tip.")
                if !store.isSupporter {
                    Text("·")
                    Button {
                        Task { await store.restore() }
                    } label: {
                        HStack(spacing: 4) {
                            Text("Restore")
                                .underline()
                            if store.isRestoring {
                                ProgressView()
                                    .controlSize(.mini)
                            }
                        }
                    }
                    .buttonStyle(PressedButtonStyle())
                    .disabled(store.isRestoring)
                }
                #if DEBUG
                if store.isSupporter {
                    Text("·")
                    Button {
                        store.debugResetTip()
                    } label: {
                        Text("Reset (debug)")
                            .underline()
                    }
                    .buttonStyle(PressedButtonStyle())
                }
                #endif
            }
            .zenFont(13, design: .rounded)
            .foregroundStyle(Palette.ink(scheme).opacity(0.45))
            .padding(.top, 2)
        }
    }

    private func tipGrid(_ options: [TipOption]) -> some View {
        // Two columns at the largest text sizes, so prices grow instead of shrinking.
        let columns = dynamicTypeSize.isAccessibilitySize ? 2 : 3
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12), count: columns), spacing: 12) {
            ForEach(options) { option in
                TipTile(
                    option: option,
                    isPurchasing: store.purchasingProductID == option.id,
                    scheme: scheme
                ) {
                    if let product = option.product {
                        Task { await store.purchase(product) }
                    } else {
                        #if DEBUG
                        store.debugTip()
                        #endif
                    }
                }
                .disabled(store.purchasingProductID != nil)
            }
        }
    }

    private func noticeText(_ notice: SupporterStore.Notice) -> String {
        switch notice {
        case .nothingToRestore: return "No earlier tip was found on this Apple Account."
        case .failed(let message): return message
        }
    }
}

// MARK: - Tip tile

/// One tip as its own glass tile: the price large, the name under it.
private struct TipTile: View {
    let option: TipOption
    let isPurchasing: Bool
    let scheme: ColorScheme
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                ZStack {
                    // Keeps the height while the spinner shows.
                    priceText.opacity(isPurchasing ? 0 : 1)
                    if isPurchasing {
                        ProgressView()
                    }
                }
                Text(option.name)
                    .zenFont(12.5, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity, minHeight: 80)
            .padding(.horizontal, 8)
            .contentShape(Rectangle())
            .onboardingGlass(RoundedRectangle(cornerRadius: 24, style: .continuous), interactive: true)
        }
        .buttonStyle(PressedButtonStyle())
        .accessibilityLabel(Text("\(option.name), \(option.price)"))
    }

    private var priceText: some View {
        Text(option.price)
            .zenFont(22, weight: .heavy, design: .rounded)
            .monospacedDigit()
            .foregroundStyle(
                LinearGradient(
                    colors: [Palette.ink(scheme), Palette.ink(scheme).opacity(0.62)],
                    startPoint: .top,
                    endPoint: .bottom
                )
            )
            .lineLimit(1)
            .minimumScaleFactor(0.6)
    }
}

// MARK: - Icon carousel

/// The app icons to swipe through, like a fanned deck: the one in the middle
/// large and flat, the next ones smaller, turned away and tucked under it,
/// each further one peeking out a little less. Swiping only picks; the
/// button at the bottom of the page sets the icon.
private struct IconCarousel: View {
    let store: SupporterStore
    let scheme: ColorScheme
    @Binding var selectedID: String?

    private let itemSize: CGFloat = 168
    private let shadowRoom: CGFloat = 60

    private var selectedIndex: Int {
        AppIconChoice.all.firstIndex { $0.id == selectedID } ?? 0
    }

    var body: some View {
        VStack(spacing: 0) {
            carousel

            pageDots
                .padding(.top, 4)
        }
    }

    private var carousel: some View {
        GeometryReader { geometry in
            let inset = max((geometry.size.width - itemSize) / 2, 0)
            ScrollViewReader { proxy in
                ScrollView(.horizontal) {
                    // Laid out a full icon apart, so a swipe moves one icon; the
                    // fan is drawn on top of that in `fanned`. Not lazy: icons
                    // laid out off screen are still drawn inside the fan.
                    HStack(spacing: 0) {
                        ForEach(Array(AppIconChoice.all.enumerated()), id: \.element.id) { index, choice in
                            iconImage(choice)
                                .zIndex(-Double(abs(index - selectedIndex)))
                                .onTapGesture {
                                    withAnimation(.snappy) { selectedID = choice.id }
                                }
                        }
                    }
                    .scrollTargetLayout()
                }
                .scrollIndicators(.hidden)
                .scrollTargetBehavior(.viewAligned)
                .scrollPosition(id: $selectedID, anchor: .center)
                .contentMargins(.horizontal, inset, for: .scrollContent)
                .scrollClipDisabled()
                // On its first layout the scroll view snaps to the first icon
                // and writes that back, without redrawing the stacking. So
                // the current icon is picked again once that layout is done,
                // still hidden behind the push animation.
                .task {
                    try? await Task.sleep(for: .milliseconds(80))
                    let current = (AppIconChoice.all.first { store.isCurrent($0) } ?? .standard).id
                    selectedID = current
                    proxy.scrollTo(current, anchor: .center)
                }
            }
        }
        .frame(height: itemSize + 40)
        // The fan fades out toward both edges of the screen. The mask
        // reaches well above and below, so it never cuts off a shadow.
        .padding(.vertical, shadowRoom)
        .mask {
            LinearGradient(
                stops: [
                    .init(color: .clear, location: 0.03),
                    .init(color: .black, location: 0.13),
                    .init(color: .black, location: 0.87),
                    .init(color: .clear, location: 0.97),
                ],
                startPoint: .leading,
                endPoint: .trailing
            )
        }
        .padding(.vertical, -shadowRoom)
        .sensoryFeedback(.selection, trigger: selectedID)
    }

    private func iconImage(_ choice: AppIconChoice) -> some View {
        let size = itemSize
        return Image(choice.id)
            .resizable()
            .scaledToFit()
            .frame(width: size, height: size)
            .overlay(alignment: .bottomTrailing) {
                if store.isLocked(choice) {
                    Image(systemName: "lock.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(Palette.ink(scheme).opacity(0.8))
                        .frame(width: 28, height: 28)
                        // Opaque, not glass: glass reads differently on every
                        // turned icon, so the badges would not match.
                        .background(Palette.cell(scheme), in: Circle())
                        .shadow(color: .black.opacity(0.18), radius: 3, y: 1)
                        .offset(x: -4, y: -4)
                }
            }
            .visualEffect { content, proxy in
                let frame = proxy.frame(in: .scrollView(axis: .horizontal))
                let width = proxy.bounds(of: .scrollView(axis: .horizontal))?.width ?? frame.width
                // How many icons this one is from the middle: -1 is the left
                // neighbour, 1 the right one.
                let d = (frame.midX - width / 2) / size
                return content.fanned(d, size: size)
            }
            // After the turn, so every icon casts its own shadow all around
            // it, onto the page and onto the icon tucked behind it: a close,
            // fairly dark one that sets the edge apart, and a softer halo.
            .shadow(color: .black.opacity(scheme == .dark ? 0.6 : 0.3), radius: 6)
            .shadow(color: .black.opacity(scheme == .dark ? 0.4 : 0.14), radius: 20)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text(choice.title))
            .accessibilityValue(Text(accessibilityState(choice)))
            .accessibilityAddTraits(choice.id == selectedID ? [.isButton, .isSelected] : .isButton)
            .accessibilityHint(Text("Shows this icon in the middle."))
    }

    private func accessibilityState(_ choice: AppIconChoice) -> String {
        if store.isCurrent(choice) { return "In use" }
        if store.isLocked(choice) { return "Locked, unlocks with any tip" }
        return "Unlocked"
    }

    private var pageDots: some View {
        HStack(spacing: 7) {
            ForEach(Array(AppIconChoice.all.enumerated()), id: \.element.id) { index, _ in
                Circle()
                    .fill(Palette.ink(scheme).opacity(index == selectedIndex ? 0.85 : 0.2))
                    .frame(width: 6, height: 6)
            }
        }
        .accessibilityHidden(true)
    }
}

private extension VisualEffect {
    /// Places an icon `d` steps from the middle in the fan. Two neighbours
    /// show on each side, smaller and turned hard toward the middle; past
    /// those the icons slide on out of view instead of fading in place, so
    /// nothing vanishes while swiping.
    func fanned(_ d: CGFloat, size: CGFloat) -> some VisualEffect {
        let a = abs(d)
        let side: CGFloat = d < 0 ? -1 : 1
        let near = min(a, 1)
        let tucked = min(max(a - 1, 0), 1)
        let beyond = max(a - 2, 0)
        // Where the centre is drawn, in icons from the middle.
        let drawn = near * 0.62 + tucked * 0.3 + beyond * 1.0
        let scale = 1 - near * 0.26 - tucked * 0.1
        // Turn and shrink first, around the icon's own centre, and move it
        // last, so the shrink does not also shrink the move.
        return self
            .rotation3DEffect(
                .degrees(Double(-side * near) * 45),
                axis: (x: 0, y: 1, z: 0),
                perspective: 0.6
            )
            .scaleEffect(scale)
            .offset(x: side * (drawn - a) * size)
    }
}

// MARK: - Tip option

/// What a tip tile shows: a real product, or in debug builds a stand-in so
/// the layout can be seen before the products exist.
private struct TipOption: Identifiable {
    let id: String
    let price: String
    let name: String
    let product: Product?

    init(product: Product) {
        id = product.id
        price = product.displayPrice
        name = product.displayName
        self.product = product
    }

    private init(id: String, price: String, name: String) {
        self.id = id
        self.price = price
        self.name = name
        product = nil
    }

    #if DEBUG
    static let debugPreview: [TipOption] = [
        ("1,99 €", "Small Tip"), ("3,99 €", "Nice Tip"), ("6,99 €", "Kind Tip"),
        ("14,99 €", "Big Tip"), ("29,99 €", "Generous Tip"), ("49,99 €", "Huge Tip"),
    ].enumerated().map { TipOption(id: "preview-\($0.offset)", price: $0.element.0, name: $0.element.1) }
    #endif
}
