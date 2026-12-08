import SwiftUI

// MARK: - Bottom space switcher (Zen style: Icons/Emojis/Dots, no background)
//
// Layout contract: this view must NEVER grow wider than the screen.
// With many spaces the items shrink a bit and the row becomes
// horizontally scrollable (centered while it fits). The parent VStack
// (top bar, pager, switcher) therefore always keeps the screen width.

struct SpaceSwitcher: View {
    let spaces: [ZenSpace]
    @Binding var selectedIndex: Int
    let scheme: ColorScheme
    /// One glyph per bookmarks page before the first space, in page order.
    var bookmarkSources: [BookmarksSource] = [.local]
    /// The bookmarks page the pager rests on, if any.
    var showingBookmarkSource: BookmarksSource? = nil
    /// A bookmark glyph's tap: jump the pager to that source's page.
    var onSelectBookmarks: (BookmarksSource) -> Void = { _ in }

    private var isShowingBookmarks: Bool { showingBookmarkSource != nil }

    /// A bookmark glyph's scroll id: a string no space id can be.
    private static func bookmarksItemID(_ source: BookmarksSource) -> String {
        "zen.bookmarks.page.\(source)"
    }

    /// The scroll id of the glyph to center while a bookmarks page shows.
    private var shownBookmarksItemID: String {
        Self.bookmarksItemID(showingBookmarkSource ?? bookmarkSources.first ?? .local)
    }

    /// Extra items: one per bookmarks page before the first space.
    private var itemCount: Int { spaces.count + bookmarkSources.count }

    /// Shrink the touch targets slightly as the count grows so more
    /// spaces fit without scrolling; beyond that we scroll.
    private var itemSize: CGFloat {
        if itemCount <= 5 { return 40 }
        if itemCount <= 8 { return 36 }
        return 32
    }

    private var itemSpacing: CGFloat {
        if itemCount <= 5 { return 22 }
        if itemCount <= 8 { return 14 }
        return 10
    }

    private var iconSize: CGFloat {
        itemSize * 0.65
    }

    /// Height of the switcher row, and of the band it sits in. 38 leaves the
    /// 26pt icons 6pt of air below them — the gap the action bar draws its top
    /// edge into. The row used to be 40 (9pt of air), which read as a loose
    /// band between the switcher and the toolbar; the tap target stays as wide
    /// as `itemSize`.
    private var rowHeight: CGFloat { 38 }

    /// The bookmark glyph for the app's own page, a plain ring for Zen's.
    private func bookmarkGlyph(for source: BookmarksSource) -> some View {
        Image(systemName: BookmarkSourceIcon.symbol(source))
            .font(.system(size: iconSize * 0.82, weight: .semibold))
    }

    var body: some View {
        GeometryReader { geo in
            let available = geo.size.width
            // Content width including the side padding used inside the scroll view.
            let hasDivider = !bookmarkSources.isEmpty && !spaces.isEmpty
            let contentWidth = CGFloat(itemCount) * itemSize
                + CGFloat(max(0, itemCount - 1)) * itemSpacing
                + (hasDivider ? 1.5 + itemSpacing : 0) // the rule and its gap
                + 40 // leading + trailing padding
            let needsScroll = contentWidth > available

            ScrollViewReader { proxy in
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: itemSpacing) {
                        ForEach(bookmarkSources, id: \.self) { source in
                            let isSelected = showingBookmarkSource == source
                            Button {
                                onSelectBookmarks(source)
                            } label: {
                                bookmarkGlyph(for: source)
                                    .foregroundStyle(Palette.ink(scheme).opacity(isSelected ? 1 : 0.35))
                                    .frame(width: itemSize, height: rowHeight)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(LiquidPressButtonStyle())
                            .id(Self.bookmarksItemID(source))
                            .accessibilityLabel(Text(bookmarkSources.count > 1
                                ? BookmarkDestinationNames.sourceTitle(source)
                                : String(localized: "bookmarks.title")))
                            .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                        }

                        if !bookmarkSources.isEmpty, !spaces.isEmpty {
                            // Bookmarks are pages of their own, not spaces: a
                            // thin rule keeps the two groups apart.
                            Capsule()
                                .fill(Palette.ink(scheme).opacity(0.18))
                                .frame(width: 1.5, height: iconSize * 0.9)
                                .accessibilityHidden(true)
                        }

                        ForEach(Array(spaces.enumerated()), id: \.element.id) { index, space in
                            let isSelected = (index == selectedIndex) && !isShowingBookmarks
                            Button {
                                withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                                    selectedIndex = index
                                }
                            } label: {
                                itemContent(for: space, isSelected: isSelected)
                                    .frame(width: itemSize, height: rowHeight)
                                    .contentShape(Rectangle())
                            }
                            .buttonStyle(LiquidPressButtonStyle())
                            .id(space.id)
                            .accessibilityLabel(Text(space.name.isEmpty ? String(localized: "share.workspace") : space.name))
                            .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                        }
                    }
                    .padding(.horizontal, 20)
                    // Center the row while it fits; grow beyond the screen
                    // (and thus scroll) once there are too many spaces.
                    .frame(minWidth: available, minHeight: rowHeight, alignment: .center)
                }
                .scrollDisabled(!needsScroll)
                .onChange(of: selectedIndex) { _, newIndex in
                    guard !isShowingBookmarks, spaces.indices.contains(newIndex) else { return }
                    withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                        proxy.scrollTo(spaces[newIndex].id, anchor: .center)
                    }
                }
                .onChange(of: isShowingBookmarks) { _, bookmarks in
                    // Leaving the bookmarks page for the selected space: the
                    // switcher may have scrolled to the leading glyph, so the
                    // selected space has to be brought back into view.
                    if bookmarks {
                        withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                            proxy.scrollTo(shownBookmarksItemID, anchor: .center)
                        }
                    } else if spaces.indices.contains(selectedIndex) {
                        withAnimation(.spring(response: 0.3, dampingFraction: 0.85)) {
                            proxy.scrollTo(spaces[selectedIndex].id, anchor: .center)
                        }
                    }
                }
                .onAppear {
                    // Ensure a restored selection (e.g. index 7 of 8) starts visible.
                    if isShowingBookmarks {
                        proxy.scrollTo(shownBookmarksItemID, anchor: .center)
                    } else if spaces.indices.contains(selectedIndex) {
                        proxy.scrollTo(spaces[selectedIndex].id, anchor: .center)
                    }
                }
            }
        }
        // Fixed height + clipped: the switcher can never push the parent
        // VStack wider than the screen, no matter how many spaces exist.
        // Exactly the row: no extra hair above or below it.
        .frame(height: rowHeight)
        .frame(maxWidth: .infinity, alignment: .center)
        .clipped()
        .animation(.spring(response: 0.25, dampingFraction: 0.8), value: selectedIndex)
    }

    @ViewBuilder
    private func itemContent(for space: ZenSpace, isSelected: Bool) -> some View {
        let opacity: Double = isSelected ? 1.0 : 0.35
        let ink = Palette.ink(scheme).opacity(opacity)

        if let icon = space.icon, !icon.isEmpty {
            ZenIconView(
                icon: icon,
                size: iconSize,
                foreground: ink
            )
            .opacity(opacity)
        } else {
            Circle()
                .fill(ink)
                .frame(width: 10, height: 10)
        }
    }
}
