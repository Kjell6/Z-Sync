import AppIntents
import SwiftUI
import WidgetKit

// MARK: - Choosing a space

struct SpaceEntity: AppEntity {
    let id: String
    let name: String

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Space"
    static var defaultQuery = SpaceQuery()

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(name)")
    }
}

struct SpaceQuery: EntityQuery {
    private func all() -> [SpaceEntity] {
        guard WidgetData.load().signedIn else { return [] }
        return (SpacesSyncService.cachedSnapshot()?.spaces ?? []).map { SpaceEntity(id: $0.id, name: $0.name) }
    }

    func entities(for identifiers: [SpaceEntity.ID]) async throws -> [SpaceEntity] {
        all().filter { identifiers.contains($0.id) }
    }

    func suggestedEntities() async throws -> [SpaceEntity] { all() }

    func defaultResult() async -> SpaceEntity? { all().first }
}

struct SelectSpaceIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "Space"
    static var description = IntentDescription("The space this widget opens.")

    @Parameter(title: "Space")
    var space: SpaceEntity?
}

/// A space for the Spaces widget's list. Its own type so the list starts
/// empty ("the first ones") instead of taking `SpaceQuery`'s default space.
struct SpaceListEntity: AppEntity {
    let id: String
    let name: String

    static var typeDisplayRepresentation: TypeDisplayRepresentation = "Space"
    static var defaultQuery = SpaceListQuery()

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(name)")
    }
}

struct SpaceListQuery: EntityQuery {
    private func all() -> [SpaceListEntity] {
        guard WidgetData.load().signedIn else { return [] }
        return (SpacesSyncService.cachedSnapshot()?.spaces ?? []).map { SpaceListEntity(id: $0.id, name: $0.name) }
    }

    func entities(for identifiers: [SpaceListEntity.ID]) async throws -> [SpaceListEntity] {
        all().filter { identifiers.contains($0.id) }
    }

    func suggestedEntities() async throws -> [SpaceListEntity] { all() }
}

/// Which spaces a Spaces widget shows, in the order picked: four on a small
/// widget, six on a medium one. Without a pick, the first spaces.
struct SelectSpacesIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "Spaces"
    static var description = IntentDescription("The spaces this widget shows.")

    @Parameter(title: "Spaces", size: [.systemSmall: 4, .systemMedium: 6])
    var spaces: [SpaceListEntity]?
}

struct AllSpacesEntry: TimelineEntry {
    let date: Date
    let spaces: [ZenSpace]
}

struct AllSpacesProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> AllSpacesEntry { AllSpacesEntry(date: .now, spaces: []) }

    func snapshot(for configuration: SelectSpacesIntent, in context: Context) async -> AllSpacesEntry {
        entry(for: configuration)
    }

    func timeline(for configuration: SelectSpacesIntent, in context: Context) async -> Timeline<AllSpacesEntry> {
        Timeline(entries: [entry(for: configuration)], policy: .never)
    }

    private func entry(for configuration: SelectSpacesIntent) -> AllSpacesEntry {
        let spaces = TaraEntry.current().spaces
        // The picked spaces that still exist, in the order picked; until
        // something is picked (or none of it is left), the first ones.
        let picked = (configuration.spaces ?? []).compactMap { pick in spaces.first { $0.id == pick.id } }
        return AllSpacesEntry(date: .now, spaces: picked.isEmpty ? spaces : picked)
    }
}

struct SpaceEntry: TimelineEntry {
    let date: Date
    /// The chosen space, or the first one when it is gone. Nil without spaces.
    let space: ZenSpace?
}

struct SpaceProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> SpaceEntry { SpaceEntry(date: .now, space: nil) }

    func snapshot(for configuration: SelectSpaceIntent, in context: Context) async -> SpaceEntry {
        entry(for: configuration)
    }

    func timeline(for configuration: SelectSpaceIntent, in context: Context) async -> Timeline<SpaceEntry> {
        Timeline(entries: [entry(for: configuration)], policy: .never)
    }

    private func entry(for configuration: SelectSpaceIntent) -> SpaceEntry {
        let spaces = TaraEntry.current().spaces
        let chosen = spaces.first { $0.id == configuration.space?.id } ?? spaces.first
        return SpaceEntry(date: .now, space: chosen)
    }
}

// MARK: - One space

/// One space as a door: its own gradient, its icon and its name. A tap opens
/// that space.
struct SpaceWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "space", intent: SelectSpaceIntent.self, provider: SpaceProvider()) { entry in
            SpaceWidgetView(space: entry.space)
                .containerBackground(for: .widget) {
                    if let space = entry.space {
                        SpaceGround(space: space)
                    } else {
                        WidgetFog()
                    }
                }
        }
        .configurationDisplayName("Space")
        .description("Open one of your Zen spaces.")
        .supportedFamilies([.systemSmall])
        .contentMarginsDisabled()
    }
}

/// A space's own gradient. A space without colours gets the tab switcher's
/// fog, in the system's light or dark.
struct SpaceGround: View {
    let space: ZenSpace
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        if space.theme?.dots.isEmpty ?? true {
            NebelwaldCard()
        } else {
            ZenSpaceGradientBackground(theme: space.theme, scheme: SpaceBackgroundBlend.tone(of: space, system: scheme))
        }
    }
}

struct SpaceWidgetView: View {
    let space: ZenSpace?
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        if let space {
            let tone = SpaceBackgroundBlend.tone(of: space, system: scheme)
            VStack(alignment: .leading, spacing: 0) {
                SpaceIcon(icon: space.icon, ink: Palette.ink(tone), side: 38)
                    .background(Palette.ink(tone).opacity(0.12), in: TileShape.shape)
                Spacer(minLength: 0)
                Text(space.name)
                    .font(.system(size: 22, weight: .bold))
                    .tracking(-0.4)
                    .lineLimit(2)
                    .minimumScaleFactor(0.7)
                    .foregroundStyle(Palette.ink(tone))
                    .padding(.leading, 2)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .padding(14)
            .environment(\.colorScheme, tone)
            .widgetURL(WidgetLink.space(id: space.id).url)
        } else {
            VStack(alignment: .leading, spacing: 2) {
                Color.clear.frame(width: 38, height: 38).ghost()
                Spacer(minLength: 0)
                Text("No spaces yet")
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(WidgetInk.primary(scheme))
                Text("Spaces come from Zen")
                    .font(.system(size: 12))
                    .foregroundStyle(WidgetInk.secondary(scheme))
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .padding(14)
            .widgetURL(WidgetLink.spaces.url)
        }
    }
}

/// A space's icon from Zen, or a plain dot when it has none.
struct SpaceIcon: View {
    let icon: String?
    let ink: Color
    var side: CGFloat = 38
    /// The glyph's share of the box: a bare icon on a card fills more of it
    /// than one sitting on a glass chip.
    var glyphScale: CGFloat = 0.52

    var body: some View {
        Group {
            if let icon, !icon.trimmingCharacters(in: .whitespaces).isEmpty {
                ZenIconView(icon: icon, size: side * glyphScale, foreground: ink)
            } else {
                Circle().fill(ink.opacity(0.7)).frame(width: side * 0.22, height: side * 0.22)
            }
        }
        .frame(width: side, height: side)
    }
}

// MARK: - All spaces

/// The spaces as tiles in their own gradients: the ones picked in Edit
/// Widget, else the first. Small holds four, medium six.
struct AllSpacesWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "all-spaces", intent: SelectSpacesIntent.self, provider: AllSpacesProvider()) { entry in
            AllSpacesWidgetView(spaces: entry.spaces)
                .containerBackground(for: .widget) { WidgetFog() }
        }
        .configurationDisplayName("Spaces")
        .description("Jump straight into a space.")
        .supportedFamilies([.systemSmall, .systemMedium])
        .contentMarginsDisabled()
    }
}

struct AllSpacesWidgetView: View {
    let spaces: [ZenSpace]
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var scheme

    private var capacity: Int { family == .systemSmall ? 4 : 6 }

    var body: some View {
        Group {
            if spaces.isEmpty {
                ZStack {
                    tiles(count: capacity) { _ in Color.clear.frame(maxWidth: .infinity, maxHeight: .infinity).ghost() }
                    VStack(spacing: 2) {
                        Text("No spaces yet").font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(WidgetInk.primary(scheme))
                        Text("Spaces come from Zen").font(.system(size: 12))
                            .foregroundStyle(WidgetInk.secondary(scheme))
                    }
                }
                .widgetURL(WidgetLink.spaces.url)
            } else {
                let shown = Array(spaces.prefix(capacity))
                tiles(count: shown.count) { index in card(shown[index]) }
            }
        }
        .padding(10)
    }

    private func columns(for count: Int) -> Int {
        family == .systemSmall ? min(2, count) : (count <= 3 ? count : count == 4 ? 2 : 3)
    }

    private func tiles<Tile: View>(count: Int, @ViewBuilder tile: @escaping (Int) -> Tile) -> some View {
        let rows = EssentialsGrid.chunk(count, columns: columns(for: count))
        var start = 0
        let ranges: [Range<Int>] = rows.map { size in
            defer { start += size }
            return start..<(start + size)
        }
        return VStack(spacing: 8) {
            ForEach(ranges, id: \.lowerBound) { range in
                HStack(spacing: 8) {
                    ForEach(range, id: \.self) { index in tile(index) }
                }
            }
        }
    }

    private func card(_ space: ZenSpace) -> some View {
        let tone = SpaceBackgroundBlend.tone(of: space, system: scheme)
        return Link(destination: WidgetLink.space(id: space.id).url) {
            VStack(alignment: .leading, spacing: 0) {
                SpaceIcon(icon: space.icon, ink: Palette.ink(tone), side: 22, glyphScale: 0.82)
                Spacer(minLength: 0)
                Text(space.name)
                    .font(.system(size: 13, weight: .bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .foregroundStyle(Palette.ink(tone))
            }
            .padding(10)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
            .modifier(CardSurface(fill: SpaceGround(space: space)))
        }
    }
}

/// A space card's gradient in the tile shape the glass tiles use.
private struct CardSurface<Fill: View>: ViewModifier {
    let fill: Fill
    @Environment(\.colorScheme) private var scheme

    /// A hairline that sets the card off its neighbours: light on the light
    /// ground, dark on the dark one.
    private var rim: Color {
        scheme == .dark ? Color.black.opacity(0.35) : Color.white.opacity(0.25)
    }

    func body(content: Content) -> some View {
        surface(content, TileShape.shape)
    }

    private func surface<S: Shape>(_ content: Content, _ shape: S) -> some View {
        content
            .background { fill.clipShape(shape) }
            .overlay(shape.stroke(rim, lineWidth: 1).clipShape(shape))
    }
}
