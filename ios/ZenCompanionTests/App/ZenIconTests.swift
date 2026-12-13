import SwiftUI
import XCTest
@testable import ZenCompanion

/// Covers the icon payloads Zen syncs for tabs and folders
/// (`ZenEmojiPicker.mjs`, `ZenSpacesSyncModel.sys.mjs`).
final class ZenIconDecoderTests: XCTestCase {
    /// Byte-for-byte the SVG `ZenEmojiPicker.#selectEmoji(emojiAsSVG:)` builds.
    private func emojiDataURL(_ emoji: String) -> String {
        let svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 32 32\"><text y=\"28\" font-size=\"28\" x=\"0\">\(emoji)</text></svg>"
        let base64 = Data(svg.utf8).base64EncodedString()
        return "data:image/svg+xml;base64,\(base64)"
    }

    func testExtractsEmojiFromZenSVGDataURL() {
        XCTAssertEqual(ZenIconDecoder.emoji(fromDataURL: emojiDataURL("📁")), "📁")
        XCTAssertEqual(ZenIconDecoder.emoji(fromDataURL: emojiDataURL("🚀")), "🚀")
        // Multi-codepoint emoji must survive too (ZWJ sequence).
        XCTAssertEqual(ZenIconDecoder.emoji(fromDataURL: emojiDataURL("👨‍👩‍👧‍👦")), "👨‍👩‍👧‍👦")
    }

    func testUnescapesXMLText() {
        XCTAssertEqual(ZenIconDecoder.emoji(fromDataURL: emojiDataURL("a&amp;b")), "a&b")
    }

    func testIgnoresNonEmojiIcons() {
        XCTAssertNil(ZenIconDecoder.emoji(fromDataURL: "chrome://browser/skin/zen-icons/selectable/baseball.svg"))
        XCTAssertNil(ZenIconDecoder.emoji(fromDataURL: "📁"))
        XCTAssertNil(ZenIconDecoder.emoji(fromDataURL: "data:image/png;base64,iVBORw0KGgo="))
        XCTAssertNil(ZenIconDecoder.emoji(fromDataURL: ""))
    }

    /// Live Zen sidebar payload: `viewBox="0 0 100 100"` and `y=".9em"`, not the picker SVG.
    func testExtractsEmojiFromLiveSidebarSVG() {
        let svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 100 100\"><text y=\".9em\" font-size=\"90\">✨</text></svg>"
        let url = "data:image/svg+xml;base64,\(Data(svg.utf8).base64EncodedString())"
        XCTAssertEqual(ZenIconDecoder.emoji(fromDataURL: url), "✨")
    }

    func testExtractsEmojiWhenCharsetPrecedesBase64() {
        let svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 32 32\"><text y=\"28\" font-size=\"28\">🚀</text></svg>"
        let url = "data:image/svg+xml;charset=utf-8;base64,\(Data(svg.utf8).base64EncodedString())"
        XCTAssertEqual(ZenIconDecoder.emoji(fromDataURL: url), "🚀")
    }

    func testExtractsEmojiFromPercentEncodedSVG() {
        let svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 32 32\"><text y=\"28\">🚀</text></svg>"
        let encoded = svg.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        XCTAssertEqual(ZenIconDecoder.emoji(fromDataURL: "data:image/svg+xml,\(encoded)"), "🚀")
    }

    func testExtractsRasterNestedInSVG() {
        let png = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")!
        let svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\"><image xlink:href=\"data:image/png;base64,\(png.base64EncodedString())\"/></svg>"
        let nested = ZenIconDecoder.embeddedRaster(in: Data(svg.utf8))
        XCTAssertEqual(nested, png)
    }

    func testFolderFlapSkipsPlainFolderEmoji() {
        XCTAssertNil(ZenIconDecoder.folderFlapIcon(nil))
        XCTAssertNil(ZenIconDecoder.folderFlapIcon(""))
        XCTAssertNil(ZenIconDecoder.folderFlapIcon("   "))
        XCTAssertNil(ZenIconDecoder.folderFlapIcon("📁"))
        XCTAssertNil(ZenIconDecoder.folderFlapIcon("📂"))
        XCTAssertNil(ZenIconDecoder.folderFlapIcon(emojiDataURL("📁")))
        XCTAssertNil(ZenIconDecoder.folderFlapIcon(emojiDataURL("📂")))
        let rocket = "chrome://browser/skin/zen-icons/selectable/rocket.svg"
        XCTAssertEqual(ZenIconDecoder.folderFlapIcon(rocket), rocket)
        XCTAssertEqual(ZenIconDecoder.folderFlapIcon(emojiDataURL("🚀")), emojiDataURL("🚀"))
        XCTAssertEqual(ZenIconDecoder.folderFlapIcon("ticket"), "ticket")
    }

    func testExtractsDataURLBytes() {
        let png = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")!
        let base64URL = "data:image/png;base64,\(png.base64EncodedString())"
        XCTAssertEqual(ZenIconDecoder.dataURLBytes(base64URL), png)
        XCTAssertNotNil(ZenIconDecoder.dataURLBytes("data:image/svg+xml,%3Csvg%3E%3C/svg%3E"))
        XCTAssertNil(ZenIconDecoder.dataURLBytes("chrome://browser/skin/zen-icons/selectable/baseball.svg"))
        XCTAssertNil(ZenIconDecoder.dataURLBytes("data:image/png;base64"))
    }
}

final class ZenIconAssetTests: XCTestCase {
    func testAssetNameForSelectableChromeURL() {
        XCTAssertEqual(
            ZenIconView.assetName(for: "chrome://browser/skin/zen-icons/selectable/baseball.svg"),
            "zen-baseball"
        )
        XCTAssertEqual(
            ZenIconView.assetName(for: "chrome://browser/skin/zen-icons/selectable/globe-1.svg"),
            "zen-globe-1"
        )
    }

    func testAssetNameForBareNamesAndFiles() {
        XCTAssertEqual(ZenIconView.assetName(for: "baseball"), "zen-baseball")
        XCTAssertEqual(ZenIconView.assetName(for: "baseball.svg"), "zen-baseball")
        XCTAssertEqual(ZenIconView.assetName(for: "baseball.png"), "zen-baseball")
        XCTAssertNil(ZenIconView.assetName(for: "   "))
    }

    private static let names = """
        airplane american-football baseball basket bed bell book
        bookmark briefcase brush bug build cafe call card chat
        checkbox circle cloud code coins construct cutlery egg
        extension-puzzle eye fast-food fish flag flame flask folder
        game-controller globe globe-1 grid-2x2 grid-3x3 heart
        ice-cream image inbox key layers leaf lightning location
        lock-closed logo-github logo-rss logo-usd mail map megaphone
        moon music navigate nuclear page palette paw people pizza
        planet present rocket school shapes shirt skull square squares
        star star-1 stats-chart sun tada terminal ticket time trash
        triangle video volume-high wallet warning water weight
        """.split(whereSeparator: \.isWhitespace)

    /// The icons are looked up by the name that syncs, so nothing in the code
    /// mentions them and an unused-asset clean-up can take one by mistake.
    func testEverySelectableIconIsInTheApp() {
        for name in Self.names {
            XCTAssertNotNil(UIImage(named: "zen-\(name)"), "zen-\(name)")
        }
    }
}

/// Covers the swipe blend in `ThemeViews.swift` (the same file as the icons
/// above): two space backgrounds mixed by the pager's live position, which the
/// spaces screen draws instead of crossfading two finished backgrounds.
final class SpaceBackgroundBlendTests: XCTestCase {
    private func space(_ hexes: [String], opacity: Double = 0.8) -> ZenSpace {
        ZenSpace(
            id: hexes.joined(),
            name: "space",
            theme: ZenSpaceTheme(gradientColors: hexes, opacity: opacity)
        )
    }

    private func side(
        _ space: ZenSpace, scheme: ColorScheme = .light, darken: Bool = false
    ) -> SpaceBackgroundSide {
        SpaceBackgroundSide(theme: space.theme, scheme: scheme, darkenDots: darken)
    }

    /// Either end of a swipe is exactly that space's own background, so a space
    /// at rest looks the same as it did before the blend existed.
    func testBlendAtEitherEndIsThatSpacesOwnBackground() {
        let dark = space(["#1B3A4B", "#2E6B6B"])
        let light = space(["#F7F1E7", "#E8D5BF"])

        let start = SpaceBackgroundBlend.between(side(dark, scheme: .dark), side(light), fraction: 0)
        assertDots(start.theme.dots, are: dark.theme?.dots ?? [])
        XCTAssertEqual(start.scheme, .dark)

        let end = SpaceBackgroundBlend.between(side(dark, scheme: .dark), side(light), fraction: 1)
        assertDots(end.theme.dots, are: light.theme?.dots ?? [])
        XCTAssertEqual(end.scheme, .light)
    }

    /// The linear-light round trip lands a hair off the exact hex, not a step.
    private func assertDots(
        _ dots: [ZenThemeDot],
        are expected: [ZenThemeDot],
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        XCTAssertEqual(dots.count, expected.count, file: file, line: line)
        for (dot, want) in zip(dots, expected) {
            XCTAssertEqual(dot.color.red, want.color.red, accuracy: 1e-6, file: file, line: line)
            XCTAssertEqual(dot.color.green, want.color.green, accuracy: 1e-6, file: file, line: line)
            XCTAssertEqual(dot.color.blue, want.color.blue, accuracy: 1e-6, file: file, line: line)
        }
    }

    /// The paper melts in linear light: by the middle of a dark-to-light swipe
    /// it has to be well past the sRGB halfway point, or the middle of every
    /// such swipe reads as a dip.
    func testMiddleOfTheSwipeIsLinearLightNotSRGB() {
        let dark = SpaceBackgroundSide(theme: nil, scheme: .dark, darkenDots: false)
        let light = SpaceBackgroundSide(theme: nil, scheme: .light, darkenDots: false)
        let middle = SpaceBackgroundBlend.between(dark, light, fraction: 0.5)
        let components = SpaceColourMix.mix(
            Palette.paperValue(.dark), Palette.paperValue(.light), at: 0.5
        )
        XCTAssertEqual(Palette.paperValue(.dark).red, 22.0 / 255.0, accuracy: 0.001)
        XCTAssertGreaterThan(components.red, 0.6)
        XCTAssertGreaterThan(middle.opacity, 0.59)
    }

    /// The content's tone changes where the blended background's own grey
    /// passes the 0.5 that decides a space's tone, not when the page settles.
    func testToneChangesWhereTheBackgroundCrossesMidGrey() {
        let dark = side(space(["#1B3A4B", "#2E6B6B"]), scheme: .dark)
        let light = side(space(["#F7F1E7", "#E8D5BF"]), scheme: .light)

        var flip: Double?
        var previous = SpaceBackgroundBlend.between(dark, light, fraction: 0).scheme
        for step in 1...200 {
            let t = Double(step) / 200
            let blend = SpaceBackgroundBlend.between(dark, light, fraction: t)
            if blend.scheme != previous {
                flip = t
                previous = blend.scheme
                break
            }
        }
        guard let flip else { return XCTFail("the tone never changed") }

        // The field the reader sees there: the base colour over the paper at
        // the drawer's alpha.
        let paper = SpaceColourMix.mix(dark.paper, light.paper, at: flip)
        let base = SpaceColourMix.mix(dark.base, light.base, at: flip)
        let raw = dark.rawOpacity + (light.rawOpacity - dark.rawOpacity) * flip
        let grey = SpaceColourMix.grey(
            SpaceColourMix.over(base, paper, alpha: SpaceBackgroundBlend.drawOpacity(raw))
        )
        XCTAssertEqual(grey, 0.5, accuracy: 0.02)
        XCTAssertGreaterThan(flip, 0)
        XCTAssertLessThan(flip, 1)
    }

    /// The same crossing found from the lighter side: a bookmarks page blending
    /// into a dark first space is a light-to-dark pair, and it has to change
    /// tone around mid grey too, not just off the page's resting position.
    func testLightToDarkPairChangesToneAroundMidGrey() {
        let neutral = SpaceBackgroundSide(
            theme: nil, scheme: .light, darkenDots: false, paper: Palette.backgroundValue(.light)
        )
        let dark = SpaceBackgroundSide(
            theme: space(["#1B3A4B", "#2E6B6B"]).theme, scheme: .dark, darkenDots: false
        )

        var flip: Double?
        var previous = SpaceBackgroundBlend.between(neutral, dark, fraction: 0).scheme
        for step in 1...200 {
            let t = Double(step) / 200
            let blend = SpaceBackgroundBlend.between(neutral, dark, fraction: t)
            if blend.scheme != previous {
                flip = t
                previous = blend.scheme
                break
            }
        }
        guard let flip else { return XCTFail("the tone never changed") }

        let paper = SpaceColourMix.mix(neutral.paper, dark.paper, at: flip)
        let base = SpaceColourMix.mix(neutral.base, dark.base, at: flip)
        let raw = neutral.rawOpacity + (dark.rawOpacity - neutral.rawOpacity) * flip
        let grey = SpaceColourMix.grey(
            SpaceColourMix.over(base, paper, alpha: SpaceBackgroundBlend.drawOpacity(raw))
        )
        XCTAssertEqual(grey, 0.5, accuracy: 0.02)
        XCTAssertGreaterThan(flip, 0.4, "the crossing sits near the middle, not at the page's rest")
        XCTAssertLessThan(flip, 0.9)
    }

    /// A pair with the same number of dots keeps that structure, so a two-dot
    /// space at rest draws exactly the gradient it always did.
    func testEqualThemesKeepTheirDotCount() {
        let a = side(space(["#1B3A4B", "#2E6B6B"]))
        let b = side(space(["#3D2B1F", "#C4785A"]))
        XCTAssertEqual(SpaceBackgroundBlend.between(a, b, fraction: 0.3).theme.dots.count, 2)
    }

    /// A space without a theme is its paper: blending into it fades the other
    /// space's gradient out instead of stacking a second one.
    func testSpaceWithoutThemeBlendsIntoItsPaper() {
        let plain = SpaceBackgroundSide(theme: nil, scheme: .light, darkenDots: false)
        XCTAssertEqual(plain.dotCount, 0)
        let plainBlend = SpaceBackgroundBlend.between(plain, plain, fraction: 0.5)
        XCTAssertTrue(plainBlend.theme.dots.isEmpty)
        XCTAssertEqual(plainBlend.scheme, .light)
    }

    /// The position picks the two spaces the swipe is between, and how far.
    func testPositionPicksTheTwoNeighbouringSpaces() {
        let spaces = [space(["#1B3A4B"]), space(["#F7F1E7"]), space(["#3D2B1F"])]
        let blend = SpaceBackgroundBlend.at(
            position: 1.5, spaces: spaces, systemScheme: .light, darkenDots: false
        )
        let expected = SpaceBackgroundBlend.between(
            side(spaces[1], scheme: .light), side(spaces[2], scheme: .light), fraction: 0.5
        )
        XCTAssertEqual(blend?.theme.dots.map(\.color), expected.theme.dots.map(\.color))
        XCTAssertNil(
            SpaceBackgroundBlend.at(position: 0, spaces: [], systemScheme: .light, darkenDots: false)
        )
    }
}

/// Covers `SpaceSwipeState.retone`: a tone change that is not a swipe — the
/// system switching appearance, or a space's theme changing — has to reach the
/// content while the pager sits still, instead of waiting for the next swipe.
@MainActor
final class SpaceSwipeStateRetoneTests: XCTestCase {
    /// The test target compiles `Shared/` itself, so its `ZenSpace` is not the
    /// one `SpaceSwipeState` (app module only) takes: name the app's.
    private func space(_ hexes: [String]?) -> ZenCompanion.ZenSpace {
        ZenCompanion.ZenSpace(
            id: hexes?.joined() ?? "plain",
            name: "space",
            theme: hexes.map { ZenCompanion.ZenSpaceTheme(gradientColors: $0, opacity: 0.8) }
        )
    }

    /// The pager's position survives a retone: only the tone is worked out again.
    func testRetoneKeepsThePosition() {
        let state = SpaceSwipeState()
        let spaces = [space(nil), space(["#1B3A4B"])]
        state.update(
            offsets: [1: 195], pageWidth: 390, spaces: spaces,
            systemScheme: .light, darkenDots: false, fallback: 0
        )
        XCTAssertEqual(state.position, 0.5, accuracy: 1e-9)

        state.retone(spaces: spaces, systemScheme: .dark, darkenDots: true)
        XCTAssertEqual(state.position, 0.5, accuracy: 1e-9)
    }

    /// A space without a theme is its paper, so its tone follows the system: a
    /// switch to dark has to reach the text with no swipe at all.
    func testUnthemedSpaceFollowsTheNewSystemScheme() {
        let state = SpaceSwipeState()
        let spaces = [space(nil)]
        state.update(
            offsets: [0: 0], pageWidth: 390, spaces: spaces,
            systemScheme: .light, darkenDots: false, fallback: 0
        )
        XCTAssertEqual(state.scheme, .light)

        state.retone(spaces: spaces, systemScheme: .dark, darkenDots: true)
        XCTAssertEqual(state.scheme, .dark)

        state.retone(spaces: spaces, systemScheme: .light, darkenDots: false)
        XCTAssertEqual(state.scheme, .light)
    }

    /// A themed space keeps its own tone whatever the system does.
    func testThemedSpaceKeepsItsOwnTone() {
        let state = SpaceSwipeState()
        let spaces = [space(["#1B3A4B", "#2E6B6B"])]
        state.update(
            offsets: [0: 0], pageWidth: 390, spaces: spaces,
            systemScheme: .light, darkenDots: false, fallback: 0
        )
        XCTAssertEqual(state.scheme, .dark)

        state.retone(spaces: spaces, systemScheme: .light, darkenDots: false)
        XCTAssertEqual(state.scheme, .dark)
        state.retone(spaces: spaces, systemScheme: .dark, darkenDots: true)
        XCTAssertEqual(state.scheme, .dark)
    }

    /// Before the first sync there are no spaces, and a retone leaves the state
    /// alone rather than inventing a tone.
    func testRetoneWithoutSpacesChangesNothing() {
        let state = SpaceSwipeState()
        state.retone(spaces: [], systemScheme: .dark, darkenDots: true)
        XCTAssertNil(state.scheme)
        XCTAssertEqual(state.position, 0)
    }
}

/// Covers the pager positions before the first space: with two bookmark pages
/// in front, every bookmark page reads in the neutral system tone at rest, and
/// only the swipe from the last one into the first space blends into that
/// space's own tone.
@MainActor
final class SpaceSwipeStateLeadingPagesTests: XCTestCase {
    /// The test target compiles `Shared/` itself, so its `ZenSpace` is not the
    /// one `SpaceSwipeState` (app module only) takes: name the app's.
    private func space(_ hexes: [String]?) -> ZenCompanion.ZenSpace {
        ZenCompanion.ZenSpace(
            id: hexes?.joined() ?? "plain",
            name: "space",
            theme: hexes.map { ZenCompanion.ZenSpaceTheme(gradientColors: $0, opacity: 0.85) }
        )
    }

    private let width: CGFloat = 390

    /// The offsets the space pages report while the pager rests at `position`:
    /// space `i` stands `(i - position)` pages from the pager's leading edge.
    private func offsets(for position: Double, count: Int) -> [Int: CGFloat] {
        Dictionary(uniqueKeysWithValues: (0..<count).map {
            ($0, CGFloat(Double($0) - position) * width)
        })
    }

    private func state(
        at position: Double,
        spaces: [ZenCompanion.ZenSpace],
        systemScheme: ColorScheme = .light
    ) -> SpaceSwipeState {
        let swipe = SpaceSwipeState()
        swipe.update(
            offsets: offsets(for: position, count: spaces.count),
            pageWidth: width,
            spaces: spaces,
            systemScheme: systemScheme,
            darkenDots: systemScheme == .dark,
            fallback: Int(position.rounded()),
            leadingPages: 2
        )
        return swipe
    }

    /// Both bookmark pages keep the position the pager really rests at, and the
    /// neutral tone that goes with it.
    func testBothBookmarkPagesRestInTheSystemTone() {
        let spaces = [space(["#1B3A4B", "#2E6B6B"]), space(nil)]
        for position in [-2.0, -2.0 + 1e-9, -1.0, -1.0 + 1e-9] {
            let swipe = state(at: position, spaces: spaces)
            XCTAssertEqual(swipe.position, position, accuracy: 1e-6, "at \(position)")
            XCTAssertEqual(swipe.scheme, .light, "at \(position)")
        }
    }

    /// Regression: the pager settles a hair short of the page, and the ink must
    /// not jump to the dark first space's tone for that sliver of a fraction —
    /// that left white text on the bookmarks page's near-white surface.
    func testAThousandthOfASwipeStaysNeutral() {
        let spaces = [space(["#1B3A4B", "#2E6B6B"])]
        let swipe = state(at: -1.0007, spaces: spaces)
        XCTAssertEqual(swipe.position, -1.0007, accuracy: 1e-6)
        XCTAssertEqual(swipe.scheme, .light)
    }

    /// Pulling the first space in does blend: the ink follows the background's
    /// own crossing into that space's dark tone before the page settles.
    func testSwipeIntoTheFirstSpaceBlendsToItsTone() {
        let spaces = [space(["#1B3A4B", "#2E6B6B"])]
        XCTAssertEqual(state(at: -0.5, spaces: spaces).scheme, .light)
        XCTAssertEqual(state(at: -0.2, spaces: spaces).scheme, .dark)
    }

    /// The same the other way round: a light first space on a dark system keeps
    /// the neutral dark tone at rest and only turns light once pulled in.
    func testDarkSystemKeepsTheNeutralToneUntilTheLightSpaceIsPulledIn() {
        let spaces = [space(["#F7F1E7", "#E8D5BF"])]
        XCTAssertEqual(state(at: -1.0007, spaces: spaces, systemScheme: .dark).scheme, .dark)
        XCTAssertEqual(state(at: -0.2, spaces: spaces, systemScheme: .dark).scheme, .light)
    }
}
