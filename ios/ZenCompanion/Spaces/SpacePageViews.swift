import SwiftUI
import Observation

// MARK: - One space page

// MARK: - Space page container with interactive essentials pinning

struct SpacePageContainer: View {
    let space: ZenSpace
    let essentials: [ZenTab]
    /// True when the previous/next page shows an identical essentials grid;
    /// the grid is then kept screen-fixed during the swipe.
    let prevSharesEssentials: Bool
    let nextSharesEssentials: Bool
    /// The tone this space's own content reads against. While a swipe is in
    /// flight the pager's blended tone wins (see `SpaceSwipeState`), so the
    /// background and everything on it never disagree.
    let spaceScheme: ColorScheme
    /// This page's place in the pager, so the background can follow where the
    /// swipe has actually got to.
    var index: Int = 0
    /// The pager's live position. Read here, not in the pager's own body, so a
    /// moving finger invalidates the pages only when the tone changes.
    var swipe: SpaceSwipeState? = nil
    let containerWidth: CGFloat
    /// Width of one pager page. Wider than `containerWidth` when the window
    /// is wider than the centred column (iPad, iPhone sideways); a swipe then
    /// moves the page by this much.
    var pagerWidth: CGFloat? = nil
    /// Name of the pager's coordinate space. The page position is measured
    /// against the pager, not the screen, so side safe areas and the column
    /// inset do not read as a swipe.
    var pagerSpace: String? = nil
    /// How many essentials share a grid row (Advanced setting).
    var essentialsColumns: EssentialsColumns = .automatic
    var onRefresh: () async -> Void = {}
    var onOpenTab: (ZenTab, ZenSpace) -> Void = { _, _ in }
    var onDeleteTab: (String) async -> Void = { _ in }
    var onRenameTab: (String, String) async -> Void = { _, _ in }
    var onMoveTab: (String, String?) async -> Void = { _, _ in }
    var onPinTab: (String) async -> Void = { _ in }

    var body: some View {
        GeometryReader { pageGeo in
            // How far the page has been swiped from its resting place: 0 when
            // it fills the pager, ±pageWidth when it has just left it. Measured
            // against the pager, not the screen: the pager need not start at
            // the screen's left edge (it is inset beside the browser card), and
            // the page itself is centred in a wider pager page.
            let pageWidth = pagerWidth ?? containerWidth
            let columnInset = (pageWidth - containerWidth) / 2
            let minX = pageGeo.frame(in: .named(pagerSpace ?? SpacesPagerSpace.name)).minX - columnInset
            // The background's tone on the screen right now: the reader sees
            // one background, so every page draws its content against it.
            let scheme = swipe?.scheme ?? spaceScheme

            // Page is only active on-screen when within (-pageWidth, pageWidth)
            let isVisible: Bool = (minX > -pageWidth + 0.5 && minX < pageWidth - 0.5)

            // Pin essentials ONLY when this space is actively on screen and being swiped to the left towards a space with an identical grid
            let isPinning: Bool = (minX < -0.5 && minX > -pageWidth + 0.5 && nextSharesEssentials)

            // When swiping towards a previous space with an identical grid,
            // the left neighbor is already pinning its essentials on screen.
            // Hide our own essentials while minX > 0.5 to prevent drawing two identical semi-transparent grids on top of each other!
            let isHiddenByOverlappingNeighbor: Bool = (minX > 0.5 && prevSharesEssentials)

            let xOffset: CGFloat = isPinning ? -minX : 0
            let opacity: Double = (isVisible && !isHiddenByOverlappingNeighbor) ? 1 : 0

            VStack(spacing: 0) {
                if !essentials.isEmpty {
                    EssentialsGrid(
                        tabs: essentials,
                        scheme: scheme,
                        columns: essentialsColumns,
                        onOpen: { tab in onOpenTab(tab, space) },
                        onRenameTab: onRenameTab
                    )
                    // 4pt under the status-bar inset: the grid is the first
                    // thing on screen, anything more reads as a gap.
                    .padding(.top, 4)
                    .padding(.bottom, 6)
                    .offset(x: xOffset)
                    .opacity(opacity)
                }

                SpacePageView(
                    space: space,
                    scheme: scheme,
                    onRefresh: onRefresh,
                    onOpenTab: { tab in onOpenTab(tab, space) },
                    onDeleteTab: onDeleteTab,
                    onRenameTab: onRenameTab,
                    onMoveTab: onMoveTab,
                    onPinTab: onPinTab
                )
            }
            .frame(width: containerWidth)
            // The background needs the live fraction, not just the page index:
            // this is the same measurement the essentials pinning already uses.
            .preference(key: SpacePageOffsetKey.self, value: [index: minX])
        }
    }
}

// MARK: - One space page


private struct SpacePageView: View {
    let space: ZenSpace
    let scheme: ColorScheme
    let onRefresh: () async -> Void
    var onOpenTab: (ZenTab) -> Void = { _ in }
    var onDeleteTab: (String) async -> Void = { _ in }
    var onRenameTab: (String, String) async -> Void = { _, _ in }
    var onMoveTab: (String, String?) async -> Void = { _, _ in }
    var onPinTab: (String) async -> Void = { _ in }

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @State private var containerHeight: CGFloat = 0
    @State private var contentHeight: CGFloat = 0
    @State private var scrollOffsetY: CGFloat = 0

    private var showTopStroke: Bool {
        scrollOffsetY < -2
    }

    private var showBottomStroke: Bool {
        let maxScroll = max(0, contentHeight - containerHeight)
        return maxScroll > 4 && (-scrollOffsetY < maxScroll - 4)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            title

            GeometryReader { geo in
                ZStack(alignment: .top) {
                    ScrollView(.vertical, showsIndicators: false) {
                        VStack(alignment: .leading, spacing: 0) {
                            // Top anchor to track exact scroll position relative to container
                            GeometryReader { anchorGeo in
                                Color.clear.preference(
                                    key: ScrollAnchorPreferenceKey.self,
                                    value: anchorGeo.frame(in: .named("spaceContainer_\(space.id)")).minY
                                )
                            }
                            .frame(height: 0)

                            ForEach(space.pinned) { item in
                            switch item {
                            case .tab(let tab):
                                TabRow(
                                    tab: tab,
                                    scheme: scheme,
                                    deletable: true,
                                    currentFolderId: nil,
                                    moveSpace: space,
                                    onOpen: { onOpenTab(tab) },
                                    onDelete: { await onDeleteTab(tab.id) },
                                    onRename: { label in await onRenameTab(tab.id, label) },
                                    onMove: { folderId in await onMoveTab(tab.id, folderId) }
                                )
                                .padding(.horizontal, 20)
                            case .folder(let folder):
                                FolderBlock(
                                    folder: folder,
                                    scheme: scheme,
                                    onOpenTab: onOpenTab,
                                    onDeleteTab: onDeleteTab,
                                    onRenameTab: onRenameTab,
                                    onMoveTab: onMoveTab,
                                    moveSpace: space
                                )
                            case .split(let split):
                                SplitRow(
                                    split: split,
                                    scheme: scheme,
                                    onOpenTab: onOpenTab,
                                    onDelete: { await onDeleteTab(split.id) }
                                )
                                .padding(.horizontal, 20)
                            }
                        }

                        // Normal (unpinned) tabs synced via the desktop opt-in
                        // `zen.spaces-sync.normal-tabs`. Separated from the
                        // pinned section by a divider, in sidebar order.
                        if !space.tabs.isEmpty {
                            if !space.pinned.isEmpty {
                                // Ink-based line (not `Divider()`): adapts to
                                // light/dark spaces and stays visible on dark
                                // gradients. 1pt at 35% ink so the pinned /
                                // normal section break actually reads.
                                Rectangle()
                                    .fill(Palette.ink(scheme).opacity(0.35))
                                    .frame(height: 1)
                                    .padding(.horizontal, 20)
                                    .padding(.vertical, 10)
                            }
                            ForEach(space.tabs) { item in
                                switch item {
                                case .tab(let tab):
                                    TabRow(
                                        tab: tab,
                                        scheme: scheme,
                                        deletable: true,
                                        isNormalTab: true,
                                        onOpen: { onOpenTab(tab) },
                                        onDelete: { await onDeleteTab(tab.id) },
                                        onRename: { label in await onRenameTab(tab.id, label) },
                                        onPin: { await onPinTab(tab.id) }
                                    )
                                    .padding(.horizontal, 20)
                                case .split(let split):
                                    SplitRow(
                                        split: split,
                                        scheme: scheme,
                                        onOpenTab: onOpenTab,
                                        onDelete: { await onDeleteTab(split.id) }
                                    )
                                    .padding(.horizontal, 20)
                                case .folder(let folder):
                                    FolderBlock(
                                        folder: folder,
                                        scheme: scheme,
                                        onOpenTab: onOpenTab,
                                        onDeleteTab: onDeleteTab,
                                        onRenameTab: onRenameTab,
                                        onMoveTab: onMoveTab,
                                        moveSpace: space
                                    )
                                }
                            }
                        }

                        if space.pinned.isEmpty && space.tabs.isEmpty {
                            Text("tabs.empty")
                                .zenFont(14, design: .rounded)
                                .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                                .padding(.horizontal, 20)
                                .padding(.top, 12)
                                .padding(.bottom, 6)
                        }
                    }
                    .padding(.top, 4)
                    // Air between the last row and the space switcher below.
                    // 10 is what the switcher band's own 6pt does not already
                    // cover; 24 read as a hole above the switcher.
                    .padding(.bottom, 10)
                    .background(
                        GeometryReader { contentGeo in
                            Color.clear.preference(
                                key: ContentHeightPreferenceKey.self,
                                value: contentGeo.size.height
                            )
                        }
                    )
                }
                // .always (not .basedOnSize): pull-to-refresh needs the
                // vertical bounce even when the content is shorter than the
                // viewport, otherwise .refreshable never triggers.
                .scrollBounceBehavior(.always, axes: .vertical)
                .refreshable { await onRefresh() }
                .onScrollGeometryChangeCompat(
                    onOffsetChange: { y in scrollOffsetY = -y },
                    onContentHeightChange: { h in contentHeight = h },
                    onContainerHeightChange: { ch in containerHeight = ch }
                )

                // Top Stroke (Visible only when content is scrolled past top edge)
                if showTopStroke {
                    Rectangle()
                        .fill(Palette.ink(scheme).opacity(0.12))
                        .frame(height: 0.5)
                        .frame(maxWidth: .infinity, alignment: .top)
                        .transition(.opacity)
                }

                // Bottom Stroke (Visible only when remaining content extends below bottom edge)
                if showBottomStroke {
                    Rectangle()
                        .fill(Palette.ink(scheme).opacity(0.12))
                        .frame(height: 0.5)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottom)
                        .transition(.opacity)
                }
            }
            .coordinateSpace(name: "spaceContainer_\(space.id)")
            .animation(.easeInOut(duration: 0.18), value: showTopStroke)
            .animation(.easeInOut(duration: 0.18), value: showBottomStroke)
            .onPreferenceChange(ScrollAnchorPreferenceKey.self) { minY in
                scrollOffsetY = minY
            }
            .onPreferenceChange(ContentHeightPreferenceKey.self) { h in
                contentHeight = h
            }
            .onAppear {
                containerHeight = geo.size.height
            }
            .onChange(of: geo.size.height) { _, newHeight in
                containerHeight = newHeight
            }
        }
        }
    }

    private var title: some View {
        // The icon occupies the same 28pt leading slot and 12pt gap as a tab
        // row's favicon, so header and tab titles share one text column.
        HStack(spacing: 12) {
            if let icon = space.icon, !icon.isEmpty {
                ZenIconView(icon: icon, size: 24, foreground: Palette.ink(scheme))
                    .frame(width: 28, height: 28, alignment: .leading)
            }
            Text(space.name.isEmpty ? String(localized: "share.workspace") : space.name)
                .zenFont(20, weight: .bold, design: .rounded)
                .tracking(-0.3)
                .foregroundStyle(Palette.ink(scheme))
                .lineLimit(dynamicTypeSize.isAccessibilitySize ? 2 : 1)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 20)
        .padding(.top, 2)
        .padding(.bottom, 8)
        .accessibilityElement(children: .combine)
    }

}

/// The spaces pager's coordinate space, so a page knows where it stands
/// within the pager wherever the pager sits on screen.
enum SpacesPagerSpace {
    static let name = "SpacesPager"
}

/// Where each space page stands in the pager: its index against its distance
/// in points from its resting place. The background reads it so it can blend
/// with the finger instead of waiting for a page to settle.
struct SpacePageOffsetKey: PreferenceKey {
    static var defaultValue: [Int: CGFloat] = [:]
    static func reduce(value: inout [Int: CGFloat], nextValue: () -> [Int: CGFloat]) {
        value.merge(nextValue()) { _, new in new }
    }
}

/// The pager's live position, and the tone the spaces screen has to read
/// against there. Deliberately not the view's own state: reading it in the
/// background (and in the pages' tone only) keeps a moving finger from
/// rebuilding the pages or the browser.
@MainActor
@Observable
final class SpaceSwipeState {
    /// Continuous position in pages: 1.25 is a quarter of the way from the
    /// second space to the third. Negative values are the bookmarks page the
    /// pager keeps before the first space.
    private(set) var position: Double = 0
    /// The tone at `position`, nil until the pager has reported once.
    private(set) var scheme: ColorScheme?
    /// Pages before the first space that belong to no space (the bookmarks
    /// page). Their position is -1, -2, …
    private(set) var leadingPages = 0

    /// Takes the pager's page offsets and settles on the space the finger is
    /// closest to: the page with the smallest offset is the one moving, and
    /// its own distance from rest is the fraction.
    func update(
        offsets: [Int: CGFloat],
        pageWidth: CGFloat,
        spaces: [ZenSpace],
        systemScheme: ColorScheme,
        darkenDots: Bool,
        fallback: Int,
        leadingPages: Int = 0
    ) {
        self.leadingPages = leadingPages
        guard !spaces.isEmpty else { return }
        let first = -Double(leadingPages)
        let last = Double(spaces.count - 1)
        let moved: Double
        if pageWidth > 0, let shown = offsets.min(by: { abs($0.value) < abs($1.value) }) {
            moved = Double(shown.key) - Double(shown.value / pageWidth)
        } else {
            // Nothing reported yet (first frame): the selected space is the
            // only thing known.
            moved = Double(fallback)
        }
        let next = min(max(moved, first), last)
        // Only write on a real change: an idle pager repeats the same offsets,
        // and every write invalidates the views reading it.
        if position != next { position = next }
        if let newTone = tone(
            at: next,
            spaces: spaces,
            systemScheme: systemScheme,
            darkenDots: darkenDots
        ), scheme != newTone {
            scheme = newTone
        }
    }

    /// Works the tone out again where the pager stands, for a change that is
    /// not a swipe: the system switching between light and dark, or a space's
    /// theme changing. Without it the text kept the old tone until the next
    /// swipe.
    func retone(spaces: [ZenSpace], systemScheme: ColorScheme, darkenDots: Bool) {
        guard !spaces.isEmpty else { return }
        guard let newTone = tone(
            at: position,
            spaces: spaces,
            systemScheme: systemScheme,
            darkenDots: darkenDots
        ) else { return }
        if scheme != newTone { scheme = newTone }
    }

    /// The tone the content reads against at a continuous pager position.
    ///
    /// Before the first space (the bookmarks page, positions below 0) this is
    /// the same blend the background draws there: the app's neutral page
    /// melting into the first space's theme. Using the system tone across that
    /// whole interval would leave light text over a nearly light background
    /// (or the reverse) until the swipe finished at 0.
    private func tone(
        at position: Double,
        spaces: [ZenSpace],
        systemScheme: ColorScheme,
        darkenDots: Bool
    ) -> ColorScheme? {
        guard !spaces.isEmpty else { return nil }
        guard position < 0, let first = spaces.first else {
            return SpaceBackgroundBlend.at(
                position: max(position, 0),
                spaces: spaces,
                systemScheme: systemScheme,
                darkenDots: darkenDots
            )?.scheme
        }
        let neutral = SpaceBackgroundSide(
            theme: nil,
            scheme: systemScheme,
            darkenDots: darkenDots,
            paper: Palette.backgroundValue(systemScheme)
        )
        let side = SpaceBackgroundSide(
            theme: first.theme,
            scheme: SpaceBackgroundBlend.tone(of: first, system: systemScheme),
            darkenDots: darkenDots
        )
        let fraction = min(max(position + 1, 0), 1)
        return SpaceBackgroundBlend.between(neutral, side, fraction: fraction).scheme
    }
}
