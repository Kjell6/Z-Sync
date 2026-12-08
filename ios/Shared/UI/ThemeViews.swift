import SwiftUI
import UIKit

/// Toolbars use icons only — never visible text. VoiceOver still gets a label.
struct ToolbarIconButton: View {
    var systemName: String
    var accessibilityKey: LocalizedStringKey
    var action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 16, weight: .semibold))
        }
        .accessibilityLabel(Text(accessibilityKey))
    }
}

struct ZenMark: View {
    var scheme: ColorScheme
    var size: CGFloat = 34

    var body: some View {
        Image("AppMark")
            .resizable()
            .scaledToFill()
            .frame(width: size, height: size)
            .clipShape(RoundedRectangle(cornerRadius: size * 0.26, style: .continuous))
            .accessibilityHidden(true)
    }
}

/// Decodes the icon payloads Zen syncs for tabs and folders.
///
/// Static tab icons and folder user icons come from Zen's emoji picker
/// (`ZenEmojiPicker.mjs`): selectable SVGs are sent as
/// `chrome://browser/skin/zen-icons/selectable/<name>.svg`, emoji are sent as
/// `data:image/svg+xml;base64,…` wrapping a one-node `<text>` SVG. Favicon
/// payloads (non-static tabs) are plain `data:` image URLs.
enum ZenIconDecoder {
    /// The emoji inside a Zen emoji-as-SVG data URL, nil for every other icon.
    ///
    /// The picker writes `data:image/svg+xml;base64,…`. Live sidebar icons also
    /// arrive as `charset=utf-8` base64 and as percent-encoded SVG, both with
    /// the same `<text>` node (`viewBox="0 0 32 32"` or `0 0 100 100`).
    static func emoji(fromDataURL raw: String) -> String? {
        guard let svg = svgDocument(from: raw),
              let text = firstTextNode(in: svg) else { return nil }
        let emoji = unescapeXML(text).trimmingCharacters(in: .whitespacesAndNewlines)
        return emoji.isEmpty ? nil : emoji
    }

    /// SVG source of a `data:image/svg+xml` URL, base64 or percent-encoded.
    static func svgDocument(from raw: String) -> String? {
        guard raw.lowercased().hasPrefix("data:image/svg+xml"),
              let data = dataURLBytes(raw),
              let svg = String(data: data, encoding: .utf8),
              svg.range(of: "<svg", options: .caseInsensitive) != nil else { return nil }
        return svg
    }

    /// Bitmap bytes nested in an SVG `<image href="data:image/…">`. Zen syncs
    /// some static icons this way; the outer SVG itself is not a bitmap.
    static func embeddedRaster(in data: Data) -> Data? {
        guard let svg = String(data: data, encoding: .utf8) else { return nil }
        return embeddedRaster(inSVG: svg)
    }

    static func embeddedRaster(inSVG svg: String) -> Data? {
        guard let href = firstImageHref(in: svg) else { return nil }
        return dataURLBytes(unescapeXML(href))
    }

    /// Icon drawn inside the folder flap. Empty and the plain folder emojis
    /// (raw or wrapped in Zen's emoji SVG) stay nil: the silhouette is enough.
    static func folderFlapIcon(_ raw: String?) -> String? {
        guard let icon = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !icon.isEmpty else {
            return nil
        }
        let glyph = emoji(fromDataURL: icon) ?? icon
        return isPlainFolderEmoji(glyph) ? nil : icon
    }

    private static func isPlainFolderEmoji(_ value: String) -> Bool {
        let stripped = value.replacingOccurrences(of: "\u{FE0F}", with: "")
        return stripped == "📁" || stripped == "📂"
    }

    /// Raw bytes of any `data:` URL, base64 or percent-encoded.
    static func dataURLBytes(_ raw: String) -> Data? {
        guard raw.hasPrefix("data:"), let comma = raw.firstIndex(of: ",") else { return nil }
        let meta = raw[..<comma].lowercased()
        let payload = String(raw[raw.index(after: comma)...])
        if meta.contains(";base64") {
            return Data(base64Encoded: payload, options: [.ignoreUnknownCharacters])
        }
        return payload.removingPercentEncoding?.data(using: .utf8)
    }

    private static func firstTextNode(in svg: String) -> String? {
        guard let open = svg.range(of: "<text"),
              let openEnd = svg.range(of: ">", range: open.upperBound..<svg.endIndex),
              let close = svg.range(of: "</text", range: openEnd.upperBound..<svg.endIndex)
        else { return nil }
        return String(svg[openEnd.upperBound..<close.lowerBound])
    }

    /// First `<image>` / `<img>` href that is itself a `data:image/` URL.
    private static func firstImageHref(in svg: String) -> String? {
        guard let marker = svg.range(of: "href", options: .caseInsensitive) else { return nil }
        var rest = svg[marker.upperBound...]
        while true {
            guard let eq = rest.range(of: "=") else { return nil }
            var after = rest[eq.upperBound...].drop(while: { $0 == " " || $0 == "\n" || $0 == "\t" })
            guard let quote = after.first, quote == "\"" || quote == "'" else { return nil }
            after = after.dropFirst()
            guard let end = after.firstIndex(of: quote) else { return nil }
            let href = String(after[..<end])
            if href.lowercased().hasPrefix("data:image/") { return href }
            guard let next = after[after.index(after: end)...].range(of: "href", options: .caseInsensitive) else {
                return nil
            }
            rest = after[next.lowerBound...]
        }
    }

    private static func unescapeXML(_ text: String) -> String {
        text
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&amp;", with: "&")
    }
}

/// Renders Zen vector SVG assets, synced data-URL icons, fallback emojis or dots.
struct ZenIconView: View {
    let icon: String?
    var size: CGFloat = 20
    var foreground: Color? = nil

    var body: some View {
        if let icon = icon?.trimmingCharacters(in: .whitespacesAndNewlines), !icon.isEmpty {
            ZStack {
                if let emoji = ZenIconDecoder.emoji(fromDataURL: icon) {
                    Text(emoji)
                        .font(.system(size: size * 0.90))
                        .lineLimit(1)
                        .fixedSize()
                } else if icon.hasPrefix("data:") {
                    // Non-emoji data payloads (e.g. favicon raster bytes, or an
                    // SVG that only wraps one). Never fall through to the text
                    // branch: a base64 blob must not render as text.
                    if let data = ZenIconDecoder.dataURLBytes(icon),
                       let image = FaviconDecoder.image(from: data)
                        ?? ZenIconDecoder.embeddedRaster(in: data).flatMap(FaviconDecoder.image(from:)) {
                        Image(uiImage: image)
                            .resizable()
                            .interpolation(.high)
                            .aspectRatio(contentMode: .fit)
                            .frame(width: size * 0.88, height: size * 0.88)
                    }
                } else if let asset = Self.assetName(for: icon), UIImage(named: asset) != nil {
                    Image(asset)
                        .renderingMode(.template)
                        .resizable()
                        .aspectRatio(contentMode: .fit)
                        .frame(width: size * 0.88, height: size * 0.88)
                        .foregroundStyle(foreground ?? .primary)
                } else if icon.count <= 2 || !icon.contains("/") {
                    Text(icon)
                        .font(.system(size: size * 0.90))
                        .lineLimit(1)
                        .fixedSize()
                } else {
                    Circle()
                        .fill(foreground ?? .primary)
                        .frame(width: size * 0.38, height: size * 0.38)
                }
            }
            .frame(width: size, height: size, alignment: .center)
        }
    }

    static func assetName(for raw: String) -> String? {
        let clean = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if clean.isEmpty { return nil }

        // Handles full URIs like chrome://browser/skin/zen-icons/selectable/baseball.svg
        // or filenames like baseball.svg / baseball
        let lastSegment = clean.components(separatedBy: "/").last ?? clean
        let base = lastSegment
            .replacingOccurrences(of: ".svg", with: "")
            .replacingOccurrences(of: ".png", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)

        if base.isEmpty { return nil }
        return "zen-\(base)"
    }
}

/// One tab's leading icon: synced Zen static icon (vector asset, emoji or data
/// URL), a gear for host-less `about:`/`chrome:` pages, or the favicon. The
/// single source for tab rows, split panes and essentials tiles.
struct ZenTabIcon: View {
    let tab: ZenTab
    var size: CGFloat = 28
    let scheme: ColorScheme

    var body: some View {
        if tab.hasStaticIcon == true, let icon = tab.icon, !icon.isEmpty {
            ZenIconView(icon: icon, size: size * 0.8, foreground: Palette.ink(scheme))
                .frame(width: size, height: size)
        } else if FaviconResolver.isLocalURL(tab.url) {
            Image(systemName: "gearshape.fill")
                .font(.system(size: size * 0.54, weight: .medium))
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                .frame(width: size, height: size)
        } else {
            Favicon(
                urlString: tab.url,
                directURL: tab.iconURL,
                dataURL: FaviconResolver.usableDataURL(tab.icon),
                size: size
            )
        }
    }
}

/// Helper to render uniformly sized 24x24 icons for iOS UIMenus.
/// Guarantees that SVG icons, Emojis, and Dots all share the exact same leading slot and alignment.
enum SpaceMenuIcon {
    static func image(for icon: String?, scheme: ColorScheme = .light, inkColor: UIColor? = nil) -> UIImage {
        let size = CGSize(width: 24, height: 24)
        let renderer = UIGraphicsImageRenderer(size: size)
        let clean = icon?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let isDark = scheme == .dark
        // Mirrors `Palette.ink`: pure white in Dark, pure black in Light. The
        // warm cream it used to use is no longer part of the design language.
        let color: UIColor = inkColor ?? (isDark ? .white : .black)
        
        if !clean.isEmpty {
            if let asset = ZenIconView.assetName(for: clean), let img = UIImage(named: asset) {
                return renderer.image { _ in
                    let targetRect = CGRect(x: 3.5, y: 3.5, width: 17, height: 17)
                    img.withTintColor(color).draw(in: targetRect)
                }.withRenderingMode(.alwaysOriginal)
            } else if clean.count <= 2 || !clean.contains("/") {
                return renderer.image { _ in
                    let string = NSString(string: clean)
                    let attrs: [NSAttributedString.Key: Any] = [
                        .font: UIFont.systemFont(ofSize: 18)
                    ]
                    let strSize = string.size(withAttributes: attrs)
                    let x = (size.width - strSize.width) / 2
                    let y = (size.height - strSize.height) / 2
                    string.draw(at: CGPoint(x: x, y: y), withAttributes: attrs)
                }.withRenderingMode(.alwaysOriginal)
            }
        }
        
        // 6.5x6.5 dot for spaces without icon
        return renderer.image { ctx in
            let dotRect = CGRect(x: 8.75, y: 8.75, width: 6.5, height: 6.5)
            ctx.cgContext.setFillColor(color.cgColor)
            ctx.cgContext.fillEllipse(in: dotRect)
        }.withRenderingMode(.alwaysOriginal)
    }
}

// MARK: - Native Zen Space Gradient Engine (Matching Zen Desktop ZenGradientGenerator.mjs)

/// Renders Zen Browser workspace gradients with full fidelity to Zen Desktop's engine.
struct ZenSpaceGradientBackground: View {
    let theme: ZenSpaceTheme?
    let scheme: ColorScheme
    // TEST (dark-mode experiment, easily reverted): when true, the theme dots
    // are darkened (same hue) so Dark Mode visibly differs from Light Mode.
    // Light Mode rendering is untouched when false.
    var darkenDots: Bool = false
    /// A background already mixed for the live swipe fraction (see
    /// `SpaceBackgroundBlend`). It is drawn as one finished piece: the mix
    /// itself moves with the finger, so the crossfade below would only make it
    /// trail behind the swipe.
    var blend: SpaceBackgroundBlend? = nil

    @State private var previousTheme: ZenSpaceTheme?
    @State private var transitionProgress: Double = 1.0
    // Paper of the outgoing snapshot (set on scheme changes so the old
    // background melts as one finished piece).
    @State private var previousPaperScheme: ColorScheme?

    private var activeTexture: Double {
        theme?.texture ?? 0.0
    }

    var body: some View {
        ZStack {
            if let blend {
                blendedBackground(blend)
                    .ignoresSafeArea()
            } else if transitionProgress < 1.0 {
                // Outgoing finished background (paper + its theme already
                // mixed), fading out...
                backgroundSnapshot(
                    theme: previousTheme,
                    paperScheme: previousPaperScheme ?? scheme
                )
                .opacity(1.0 - transitionProgress)
                .ignoresSafeArea()

                // ...over the incoming finished background, fading in.
                // Blending two flattened backgrounds stays bright; stacking
                // two translucent gradients over one shared paper filtered
                // the light twice and dipped dark mid-transition.
                backgroundSnapshot(theme: theme, paperScheme: scheme)
                    .opacity(transitionProgress)
                    .ignoresSafeArea()
            } else {
                backgroundSnapshot(theme: theme, paperScheme: scheme)
                    .ignoresSafeArea()
            }

            // 4. Subtle paper noise texture (present on all spaces)
            ZenNoiseOverlay(opacity: 0.022 + min(max(blend?.texture ?? activeTexture, 0.0), 1.0) * 0.04)
                .zIndex(2)
                .ignoresSafeArea()
        }
        .onAppear {
            previousTheme = nil
            transitionProgress = 1.0
        }
        .onChange(of: theme) { oldTheme, newTheme in
            guard oldTheme != newTheme else { return }
            previousTheme = oldTheme
            transitionProgress = 0.0
            withAnimation(.easeInOut(duration: 0.28)) {
                transitionProgress = 1.0
            }
        }
        .onChange(of: scheme) { oldScheme, newScheme in
            guard oldScheme != newScheme else { return }
            previousPaperScheme = oldScheme
            // Keep the outgoing gradient in the snapshot (the theme handler
            // above doesn't run on a pure scheme change). Don't clobber an
            // outgoing theme captured by a simultaneous theme change.
            if previousTheme == nil { previousTheme = theme }
            transitionProgress = 0.0
            withAnimation(.easeInOut(duration: 0.28)) {
                transitionProgress = 1.0
            }
        }
        .onChange(of: transitionProgress) { _, newValue in
            // Transition finished: drop the outgoing layers. Otherwise old
            // themes stack up underneath forever (ghost bleed through the
            // translucent gradients) and corrupt the next switch's baseline.
            if newValue >= 1.0 {
                previousTheme = nil
                previousPaperScheme = nil
            }
        }
    }

    private func calcOpacity(for theme: ZenSpaceTheme?) -> Double {
        guard let theme, !theme.dots.isEmpty else { return 0.0 }
        return SpaceBackgroundBlend.drawOpacity(theme.opacity ?? 0.85)
    }

    /// One finished background: paper with its theme already mixed in.
    /// Snapshots are what crossfade — never the raw translucent gradients.
    @ViewBuilder
    private func backgroundSnapshot(theme: ZenSpaceTheme?, paperScheme: ColorScheme) -> some View {
        ZStack {
            Palette.paper(paperScheme)
            if let theme, !theme.dots.isEmpty {
                GradientDrawerView(theme: theme, scheme: paperScheme, darken: darkenDots)
                    .opacity(calcOpacity(for: theme))
            }
        }
    }

    /// The blended paper and dots as one finished background. The blend's dots
    /// are already darkened for the dark-mode experiment, so the drawer keeps
    /// their colour.
    private func blendedBackground(_ blend: SpaceBackgroundBlend) -> some View {
        ZStack {
            blend.paper
            GradientDrawerView(theme: blend.theme, scheme: blend.scheme)
                .opacity(blend.opacity)
        }
    }
}

extension ZenSpaceGradientBackground {
    /// A background that already follows a swipe: no crossfade of its own.
    init(blend: SpaceBackgroundBlend, darkenDots: Bool) {
        self.init(theme: nil, scheme: blend.scheme, darkenDots: darkenDots, blend: blend)
    }
}

extension ZenSpaceTheme {
    /// The dots in the order the drawer paints them: the primary first, since
    /// it is the base field the accents glow over.
    var orderedDots: [ZenThemeDot] {
        guard let primary = dots.firstIndex(where: \.isPrimary), primary > 0 else {
            return dots
        }
        var reordered = dots
        reordered.insert(reordered.remove(at: primary), at: 0)
        return reordered
    }
}

private struct GradientDrawerView: View {
    let theme: ZenSpaceTheme
    let scheme: ColorScheme
    // TEST (dark-mode experiment): darkens dots when true, no-op when false.
    var darken: Bool = false

    var body: some View {
        let dots = theme.orderedDots
        GeometryReader { geo in
            let maxDim = max(geo.size.width, geo.size.height)
            ZStack {
                if dots.isEmpty {
                    Color.clear
                } else if dots.count == 1 {
                    colorForDot(dots[0])
                } else if dots.count == 2 {
                    let baseColor = colorForDot(dots[0])
                    let accentColor = colorForDot(dots[1])

                    // Base primary color covering the whole canvas
                    baseColor

                    // Accent ambient glow in the top-right
                    RadialGradient(
                        stops: [
                            .init(color: accentColor.opacity(0.90), location: 0.0),
                            .init(color: accentColor.opacity(0.0), location: 0.85),
                        ],
                        center: UnitPoint(x: 1.0, y: 0.15),
                        startRadius: 0,
                        endRadius: maxDim * 0.95
                    )
                } else {
                    let baseColor = colorForDot(dots[0])
                    let accent1 = colorForDot(dots[1])
                    let accent2 = colorForDot(dots[2])

                    // Base primary color covering the whole canvas
                    baseColor

                    // First accent glow in the top-right
                    RadialGradient(
                        stops: [
                            .init(color: accent1.opacity(0.90), location: 0.0),
                            .init(color: accent1.opacity(0.0), location: 0.80),
                        ],
                        center: UnitPoint(x: 1.0, y: 0.12),
                        startRadius: 0,
                        endRadius: maxDim * 0.85
                    )

                    // Second accent glow in the bottom-right
                    RadialGradient(
                        stops: [
                            .init(color: accent2.opacity(0.90), location: 0.0),
                            .init(color: accent2.opacity(0.0), location: 0.80),
                        ],
                        center: UnitPoint(x: 0.85, y: 0.88),
                        startRadius: 0,
                        endRadius: maxDim * 0.85
                    )
                }
            }
        }
    }

    private func colorForDot(_ dot: ZenThemeDot) -> Color {
        // TEST (dark-mode experiment): same hue, clearly darker so Dark Mode
        // differs from Light Mode. Delete this branch to revert.
        let value = darken ? SpaceBackgroundSide.darkened(dot.color) : dot.color
        return Color(red: value.red, green: value.green, blue: value.blue)
    }
}

// MARK: - Mixing two space backgrounds for a swipe

/// Colour maths for the spaces swipe, done in linear light: mixing sRGB values
/// as they are lets a dark-to-light blend sit in a grey far darker than either
/// end suggests, which is why a crossfade dipped in the middle of a swipe.
enum SpaceColourMix {
    static func toLinear(_ value: Double) -> Double {
        value <= 0.04045 ? value / 12.92 : pow((value + 0.055) / 1.055, 2.4)
    }

    static func toSRGB(_ value: Double) -> Double {
        let clamped = min(max(value, 0), 1)
        return clamped <= 0.0031308
            ? clamped * 12.92
            : 1.055 * pow(clamped, 1 / 2.4) - 0.055
    }

    /// `a` at 0, `b` at 1, per component in linear light. Alpha blends
    /// straight: it is coverage, not light.
    static func mix(_ a: ZenColorValue, _ b: ZenColorValue, at fraction: Double) -> ZenColorValue {
        let t = min(max(fraction, 0), 1)
        func channel(_ start: Double, _ end: Double) -> Double {
            toSRGB(toLinear(start) + (toLinear(end) - toLinear(start)) * t)
        }
        return ZenColorValue(
            red: channel(a.red, b.red),
            green: channel(a.green, b.green),
            blue: channel(a.blue, b.blue),
            alpha: a.alpha + (b.alpha - a.alpha) * t
        )
    }

    /// One flat colour over another, at `alpha`.
    static func over(_ top: ZenColorValue, _ bottom: ZenColorValue, alpha: Double) -> ZenColorValue {
        let a = min(max(alpha, 0), 1) * top.alpha
        return ZenColorValue(
            red: top.red * a + bottom.red * (1 - a),
            green: top.green * a + bottom.green * (1 - a),
            blue: top.blue * a + bottom.blue * (1 - a)
        )
    }

    /// How light a colour reads. The same weights `ZenSpaceTheme.isDarkTheme`
    /// uses, so the content's tone and a space's own verdict agree.
    static func grey(_ color: ZenColorValue) -> Double {
        0.299 * color.red + 0.587 * color.green + 0.114 * color.blue
    }
}

/// One space's background, split into the parts a swipe can interpolate.
struct SpaceBackgroundSide {
    var paper: ZenColorValue
    /// Base field, then the two accents, exactly as the drawer paints them. A
    /// space with fewer dots repeats its base, which draws nothing extra, so
    /// every space has the same three slots to mix.
    var dots: [ZenColorValue]
    /// How many of `dots` the space actually draws. A blend keeps the richer
    /// of its two sides, so a pair with the same count draws exactly as one
    /// space does; padding never adds a visible accent.
    var dotCount: Int
    var rawOpacity: Double
    var texture: Double
    /// The tone this space's own content reads against.
    var scheme: ColorScheme

    init(theme: ZenSpaceTheme?, scheme: ColorScheme, darkenDots: Bool, paper: ZenColorValue? = nil) {
        self.scheme = scheme
        self.paper = paper ?? Palette.paperValue(scheme)
        texture = theme?.texture ?? 0
        let drawn = (theme?.orderedDots ?? []).map { dot in
            darkenDots ? Self.darkened(dot.color) : dot.color
        }
        guard let base = drawn.first else {
            // No gradient of its own: the paper, drawn at no alpha.
            dots = [self.paper, self.paper, self.paper]
            dotCount = 0
            rawOpacity = 0
            return
        }
        dots = [
            base,
            drawn.count > 1 ? drawn[1] : base,
            drawn.count > 2 ? drawn[2] : base,
        ]
        dotCount = min(drawn.count, 3)
        rawOpacity = theme?.opacity ?? 0.85
    }

    var base: ZenColorValue { dots.first ?? paper }

    /// The dark-mode experiment's darker shade of the same hue. Shared with
    /// `GradientDrawerView`, so a blended background darkens like a whole one.
    static func darkened(_ color: ZenColorValue) -> ZenColorValue {
        let source = UIColor(
            red: color.red, green: color.green, blue: color.blue, alpha: color.alpha
        )
        var hue: CGFloat = 0
        var saturation: CGFloat = 0
        var brightness: CGFloat = 0
        var alpha: CGFloat = 0
        guard source.getHue(
            &hue, saturation: &saturation, brightness: &brightness, alpha: &alpha
        ) else { return color }
        let darker = UIColor(
            hue: hue,
            saturation: min(saturation * 1.06, 1),
            brightness: brightness * 0.60,
            alpha: alpha
        )
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var resolved: CGFloat = 0
        guard darker.getRed(&red, green: &green, blue: &blue, alpha: &resolved) else {
            return color
        }
        return ZenColorValue(
            red: Double(red), green: Double(green), blue: Double(blue), alpha: Double(resolved)
        )
    }
}

/// Two space backgrounds mixed at the finger's swipe fraction: the paper and
/// every gradient dot blended in linear light, and the tone the content reads
/// against chosen at the instant that blend's own grey passes 0.5.
struct SpaceBackgroundBlend {
    var paper: Color
    /// Base field and both accents, already mixed.
    var theme: ZenSpaceTheme
    /// The drawer's alpha over the paper.
    var opacity: Double
    var texture: Double
    var scheme: ColorScheme

    /// The alpha the drawer paints a theme at: its own opacity, softened and
    /// clamped. One definition for a whole and for a blended background.
    static func drawOpacity(_ raw: Double) -> Double {
        min(max(raw * 0.82, 0.60), 0.85)
    }

    static func between(
        _ a: SpaceBackgroundSide,
        _ b: SpaceBackgroundSide,
        fraction: Double
    ) -> SpaceBackgroundBlend {
        let t = min(max(fraction, 0), 1)
        let paper = SpaceColourMix.mix(a.paper, b.paper, at: t)
        // The richer structure draws the pair: a space with an accent next to
        // one without shows that accent fade out, and the space without gains
        // nothing visible (its padding is its own base colour).
        let count = max(a.dotCount, b.dotCount)
        let dots = (0..<count).map { index in
            ZenThemeDot(color: SpaceColourMix.mix(dot(a, index), dot(b, index), at: t))
        }
        let raw = a.rawOpacity + (b.rawOpacity - a.rawOpacity) * t
        let texture = a.texture + (b.texture - a.texture) * t
        return SpaceBackgroundBlend(
            paper: Color(red: paper.red, green: paper.green, blue: paper.blue),
            theme: ZenSpaceTheme(dots: dots, opacity: raw, texture: texture),
            opacity: drawOpacity(raw),
            texture: texture,
            // The content follows the background, so it changes tone exactly
            // where the blend's own grey crosses — never later, when the page
            // happens to settle.
            scheme: t < toneFlip(a, b) ? a.scheme : b.scheme
        )
    }

    /// What the spaces screen shows at a continuous pager position: that far
    /// between space `floor(position)` and the one after it. Nil without
    /// spaces.
    static func at(
        position: Double,
        spaces: [ZenSpace],
        systemScheme: ColorScheme,
        darkenDots: Bool
    ) -> SpaceBackgroundBlend? {
        guard !spaces.isEmpty else { return nil }
        let last = Double(spaces.count - 1)
        let clamped = min(max(position, 0), last)
        let index = min(Int(clamped.rounded(.down)), spaces.count - 1)
        let next = min(index + 1, spaces.count - 1)
        let a = SpaceBackgroundSide(
            theme: spaces[index].theme,
            scheme: tone(of: spaces[index], system: systemScheme),
            darkenDots: darkenDots
        )
        let b = SpaceBackgroundSide(
            theme: spaces[next].theme,
            scheme: tone(of: spaces[next], system: systemScheme),
            darkenDots: darkenDots
        )
        return between(a, b, fraction: clamped - Double(index))
    }

    /// A space's own tone. Its theme decides; a space without one follows the
    /// system appearance.
    static func tone(of space: ZenSpace, system: ColorScheme) -> ColorScheme {
        guard let isDark = space.theme?.isDarkTheme else { return system }
        return isDark ? .dark : .light
    }

    private static func dot(_ side: SpaceBackgroundSide, _ index: Int) -> ZenColorValue {
        side.dots.indices.contains(index) ? side.dots[index] : side.base
    }

    /// The fraction at which the mixed field's grey passes the 0.5 that decides
    /// a space's tone: halving the same monotone function. A pair that stays on
    /// one side of it changes tone halfway, which is the only place left.
    private static func toneFlip(_ a: SpaceBackgroundSide, _ b: SpaceBackgroundSide) -> Double {
        let threshold = 0.5
        let aIsDark = fieldGrey(a, b, at: 0) < threshold
        let bIsDark = fieldGrey(a, b, at: 1) < threshold
        guard aIsDark != bIsDark else { return 0.5 }
        // `low` stays on `a`'s side of the crossing and `high` on `b`'s,
        // whichever way the field darkens. Asking only for "darker than half"
        // searches for a dark-to-light crossing, so a light-to-dark pair (the
        // bookmarks page melting into a dark first space) put the crossing next
        // to 0 and flipped the ink almost the moment the finger moved.
        var low = 0.0
        var high = 1.0
        for _ in 0..<24 {
            let mid = (low + high) / 2
            if (fieldGrey(a, b, at: mid) < threshold) == aIsDark {
                low = mid
            } else {
                high = mid
            }
        }
        return (low + high) / 2
    }

    /// The grey the base field reads as: the base colour over the paper at the
    /// drawer's alpha, which is what fills most of the screen.
    private static func fieldGrey(
        _ a: SpaceBackgroundSide,
        _ b: SpaceBackgroundSide,
        at t: Double
    ) -> Double {
        let paper = SpaceColourMix.mix(a.paper, b.paper, at: t)
        let base = SpaceColourMix.mix(a.base, b.base, at: t)
        let raw = a.rawOpacity + (b.rawOpacity - a.rawOpacity) * t
        return SpaceColourMix.grey(SpaceColourMix.over(base, paper, alpha: drawOpacity(raw)))
    }
}

// MARK: - Zero-cost Tiled Noise Texture Cache

private enum ZenNoiseImageCache {
    static let image: UIImage = {
        let size = 64
        var pixels = [UInt8](repeating: 0, count: size * size * 4)
        for i in 0..<(size * size) {
            let v = UInt8.random(in: 0...255)
            pixels[i * 4 + 0] = v
            pixels[i * 4 + 1] = v
            pixels[i * 4 + 2] = v
            pixels[i * 4 + 3] = UInt8(round(Double(v) * 0.25))
        }
        let colorSpace = CGColorSpaceCreateDeviceRGB()
        let bitmapInfo = CGBitmapInfo(rawValue: CGImageAlphaInfo.premultipliedLast.rawValue)
        guard let context = CGContext(
            data: &pixels,
            width: size,
            height: size,
            bitsPerComponent: 8,
            bytesPerRow: size * 4,
            space: colorSpace,
            bitmapInfo: bitmapInfo.rawValue
        ), let cgImage = context.makeImage() else {
            return UIImage()
        }
        return UIImage(cgImage: cgImage)
    }()
}

struct ZenNoiseOverlay: View {
    var opacity: Double

    var body: some View {
        Image(uiImage: ZenNoiseImageCache.image)
            .resizable(resizingMode: .tile)
            .opacity(opacity)
            .blendMode(.overlay)
            .allowsHitTesting(false)
    }
}
