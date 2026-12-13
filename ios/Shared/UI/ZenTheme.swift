import ImageIO
import SwiftUI
import UIKit
import UIKit.UIGestureRecognizerSubclass

enum Palette {
    // MARK: - Accent (the one brand colour)
    //
    // Change the brand colour here and nowhere else. Every tinted control
    // follows it: toggles, checkmarks, selected options, progress spinners,
    // text-field cursors, the filled primary buttons and the onboarding wash.
    // Android mirrors these values in `ui/theme/Palette.kt` (`AccentLight`,
    // `AccentDark`, `OnAccentLight`, `OnAccentDark`); keep the two in step.

    /// The app has no brand colour. Switches and spinners keep the system's
    /// own; these two are only for the few places that must fill something
    /// in (a picked option, a filled primary button). Each is the other
    /// mode's ground: the dark background (#161917) in Light and the light
    /// grouped background (#F2F4F3) in Dark.
    static let accentLight = Color(red: 22 / 255, green: 25 / 255, blue: 23 / 255)
    static let accentDark = Color(red: 242 / 255, green: 244 / 255, blue: 243 / 255)
    /// Text and glyphs on a filled accent surface in Light Mode.
    static let onAccentLight = Color.white
    /// Text and glyphs on a filled accent surface in Dark Mode.
    static let onAccentDark = Color.black

    static func accent(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? accentDark : accentLight
    }

    /// Foreground for content placed on a filled `accent` surface (the brand
    /// capsule, a picked option's dot, a numbered step).
    static func onAccent(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? onAccentDark : onAccentLight
    }

    // MARK: - Surfaces and ink

    /// The normal surface for chrome and pages: a very light cool white with
    /// the faintest green in it. Sheets use `sheet` below, grouped lists
    /// `groupedBackground`.
    static func background(_ scheme: ColorScheme) -> Color {
        let value = backgroundValue(scheme)
        return Color(red: value.red, green: value.green, blue: value.blue)
    }

    /// `background` as components, for the neutral side of the bookmarks
    /// page's swipe blend: the page and the first space mix in linear light,
    /// which needs the numbers.
    static func backgroundValue(_ scheme: ColorScheme) -> ZenColorValue {
        scheme == .dark
            ? ZenColorValue(r255: 26, g255: 29, b255: 27)
            : ZenColorValue(r255: 248, g255: 250, b255: 249)
    }

    /// The paper base under a space, and the ground of a grouped list. A
    /// space without its own colour shows this near-white tone.
    static func paper(_ scheme: ColorScheme) -> Color {
        let value = paperValue(scheme)
        return Color(red: value.red, green: value.green, blue: value.blue)
    }

    /// `paper` as components: a swipe blends the two tones in linear light
    /// instead of switching between them at one instant, which needs the
    /// numbers rather than a `Color`.
    static func paperValue(_ scheme: ColorScheme) -> ZenColorValue {
        scheme == .dark
            ? ZenColorValue(r255: 22, g255: 25, b255: 23)
            : ZenColorValue(r255: 243, g255: 245, b255: 244)
    }

    /// A sheet that fills the screen: opaque white in Light, the app's
    /// near-black in Dark. Nothing behind a sheet shows through it.
    static func sheet(_ scheme: ColorScheme) -> Color {
        scheme == .dark
            ? Color(red: 26 / 255, green: 29 / 255, blue: 27 / 255)
            : .white
    }

    /// The grouped ground behind settings, history and download cards. A step
    /// below `sheet`, so the white `cell` cards read as cards on it. Light is
    /// a near-neutral grey-white with only a trace of green, not `paper`, so tuning the grouped pages
    /// never moves a space's own ground.
    static func groupedBackground(_ scheme: ColorScheme) -> Color {
        scheme == .dark
            ? Color(red: 22 / 255, green: 25 / 255, blue: 23 / 255)
            : Color(red: 242 / 255, green: 244 / 255, blue: 243 / 255)
    }

    /// One card or row cell on a grouped list. Opaque, so the grouped tint
    /// stays behind it instead of working through it.
    static func cell(_ scheme: ColorScheme) -> Color {
        scheme == .dark
            ? Color(red: 30 / 255, green: 34 / 255, blue: 32 / 255)
            : .white
    }

    /// A separator the app draws itself on a grouped surface. System
    /// separators keep their own colour.
    static func separator(_ scheme: ColorScheme) -> Color {
        scheme == .dark
            ? Color.white.opacity(0.08)
            : Color.black.opacity(0.07)
    }

    /// The app's foreground colour: pure white in Dark, pure black in Light.
    /// It was a warm cream/near-black pair once; the cream is gone from the
    /// design language, so text and glyphs use the plain iOS extremes now.
    static func ink(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? .white : .black
    }

    /// Labels on a filled `ink` pill. Its own token, not `paper`: the label
    /// follows the foreground, not the surface. Its values match `onAccent` —
    /// both sit on a filled pill and use iOS's plain white/black pair.
    static func onInk(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? .black : .white
    }

    static func lift(_ scheme: ColorScheme) -> Color {
        scheme == .dark
            ? Color.white.opacity(0.07)
            : Color.black.opacity(0.06)
    }

    /// Continuous corner on the lift tiles. 16pt on a 44pt side is large
    /// enough to read as a squircle, and still leaves a flat edge.
    static let liftCornerRadius: CGFloat = 16

    /// Grouped cards (settings, history, downloads, the sheets' sub-pages) use
    /// the native Settings-app squircle: a big continuous corner, no rim.
    static let groupedCornerRadius: CGFloat = 26

    /// One hairline weight for every lift surface, so a tile and a settings
    /// card share the same edge. Android keeps its own slightly lighter pair
    /// in `ButtonChrome.kt`.
    static let rimWidth: CGFloat = 0.6
    static let rimOpacity: Double = 0.12
    /// The essentials' lighter hairline: flat tiles in a dense grid, where the
    /// full rim would read as a grid of outlines.
    static let essentialRimOpacity: Double = 0.07

}

extension View {
    /// Flat hairline for lift surfaces: the same dark line in Light and Dark
    /// Mode. Stays inside the shape so neighboring tiles do not share an edge.
    func glassRim(cornerRadius: CGFloat, opacity: Double = Palette.rimOpacity) -> some View {
        overlay {
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(Color.black.opacity(opacity), lineWidth: Palette.rimWidth)
                .allowsHitTesting(false)
        }
    }

    /// Same hairline on a pill. Capsules are the other lift shape in the app.
    func glassRimCapsule() -> some View {
        overlay {
            Capsule(style: .continuous)
                .strokeBorder(Color.black.opacity(Palette.rimOpacity), lineWidth: Palette.rimWidth)
                .allowsHitTesting(false)
        }
    }

    /// The one card look: lift fill plus the hairline rim, on the shared
    /// continuous corner. Every tappable card uses this so the chrome reads
    /// the same on every screen. A grouped list passes `Palette.cell` as the
    /// fill; everything floating over content keeps the default lift.
    func liftCard(
        _ scheme: ColorScheme,
        cornerRadius: CGFloat = Palette.liftCornerRadius,
        fill: Color? = nil
    ) -> some View {
        self
            .background(
                fill ?? Palette.lift(scheme),
                in: RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
            )
            .glassRim(cornerRadius: cornerRadius)
    }

    /// A card on a grouped page: opaque `cell` fill on the shared big
    /// continuous corner, with no rim and no shadow, like a Settings-app card.
    /// Rows inside keep their own separators; only the outer edge goes.
    func groupedCard(_ scheme: ColorScheme, fill: Color? = nil) -> some View {
        self.background(
            fill ?? Palette.cell(scheme),
            in: RoundedRectangle(cornerRadius: Palette.groupedCornerRadius, style: .continuous)
        )
    }

    /// Pressed state for a custom button. Starts the moment the finger goes
    /// down and stays until it lifts. Scale stays off when motion is reduced.
    func pressedFeedback(isPressed: Bool, reduceMotion: Bool) -> some View {
        self
            .scaleEffect(reduceMotion || !isPressed ? 1 : 0.94)
            .opacity(isPressed ? 0.58 : 1)
            .animation(.easeOut(duration: reduceMotion ? 0.01 : 0.08), value: isPressed)
    }
}

/// Replaces `.plain` where the label draws itself. `.plain` swallows the
/// system highlight, so a held finger otherwise changes nothing.
struct PressedButtonStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label.pressedFeedback(
            isPressed: configuration.isPressed,
            reduceMotion: reduceMotion
        )
    }
}

// MARK: - Liquid feel without the glass material

/// A button's fill (the lift color by default) with a very slight dome: narrow
/// soft bands along the top and bottom edges, blended so they keep the hue. The
/// middle stays the exact fill color.
struct DomedFill<S: Shape>: ViewModifier {
    let shape: S
    let scheme: ColorScheme
    var fill: Color? = nil

    private var dome: LinearGradient {
        let isDark = scheme == .dark
        return LinearGradient(
            stops: [
                .init(color: .white.opacity(isDark ? 0.075 : 0.105), location: 0),
                .init(color: .white.opacity(0), location: 0.24),
                .init(color: .black.opacity(0), location: 0.76),
                .init(color: .black.opacity(isDark ? 0.075 : 0.052), location: 1),
            ],
            startPoint: .top,
            endPoint: .bottom
        )
    }

    func body(content: Content) -> some View {
        content.background {
            shape.fill(fill ?? Palette.lift(scheme))
                .overlay(shape.fill(dome).blendMode(.softLight))
        }
    }
}

/// Moves like Liquid Glass without looking like it: the surface swells the
/// moment a finger lands, stretches toward a dragging finger and wobbles back
/// on release. Reduce Motion keeps the plain press.
struct LiquidPressButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        LiquidPressBody(configuration: configuration)
    }
}

private struct LiquidPressBody: View {
    let configuration: ButtonStyleConfiguration

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.isEnabled) private var isEnabled
    @State private var isTouching = false
    @State private var drag: CGSize = .zero
    @State private var size: CGSize = .zero

    /// Points added to width and height, so a pill and a circle swell alike.
    private static let grow: CGFloat = 3
    private static let maxShift: CGFloat = 4

    private var isDown: Bool { configuration.isPressed || isTouching }

    /// Follows the finger at first, then resists up to `maxShift`.
    private func rubberBand(_ value: CGFloat) -> CGFloat {
        let shift = Self.maxShift * (1 - 1 / (1 + abs(value) / (Self.maxShift * 4)))
        return value < 0 ? -shift : shift
    }

    var body: some View {
        if reduceMotion {
            configuration.label.pressedFeedback(
                isPressed: configuration.isPressed,
                reduceMotion: reduceMotion
            )
        } else if #available(iOS 18.0, *) {
            liquid.gesture(LiquidTouchTracker { translation in
                // A disabled button stays still under the finger.
                isTouching = isEnabled && translation != nil
                drag = isEnabled ? translation ?? .zero : .zero
            })
        } else {
            liquid
        }
    }

    private var liquid: some View {
        let shiftX = rubberBand(drag.width)
        let shiftY = rubberBand(drag.height)
        let grow = isDown ? Self.grow : 0
        // Stretching one way narrows the other, like a drop of liquid.
        let scaleX = 1 + (grow + abs(shiftX) - abs(shiftY) * 0.5) / max(size.width, 1)
        let scaleY = 1 + (grow + abs(shiftY) - abs(shiftX) * 0.5) / max(size.height, 1)

        return configuration.label
            .onGeometryChange(for: CGSize.self) { $0.size } action: { size = $0 }
            .scaleEffect(x: scaleX, y: scaleY)
            .offset(x: shiftX, y: shiftY)
            // The press spring is innermost so it wins on release.
            .animation(.spring(response: 0.36, dampingFraction: 0.72), value: isDown)
            .animation(.interactiveSpring(response: 0.18, dampingFraction: 0.8), value: drag)
    }
}

/// Reports a finger's travel, or nil once it is gone, without ever claiming the
/// touch: buttons keep working and a scroll view's pan ends the tracking.
@available(iOS 18.0, *)
private struct LiquidTouchTracker: UIGestureRecognizerRepresentable {
    let onChange: (CGSize?) -> Void

    func makeUIGestureRecognizer(context: Context) -> PassiveTouchRecognizer {
        let recognizer = PassiveTouchRecognizer(target: nil, action: nil)
        recognizer.onChange = onChange
        return recognizer
    }

    func updateUIGestureRecognizer(_ recognizer: PassiveTouchRecognizer, context: Context) {
        recognizer.onChange = onChange
    }
}

private final class PassiveTouchRecognizer: UIGestureRecognizer {
    var onChange: (CGSize?) -> Void = { _ in }
    private var touch: UITouch?
    private var start: CGPoint = .zero

    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    override func canPrevent(_ preventedGestureRecognizer: UIGestureRecognizer) -> Bool { false }

    override func canBePrevented(by preventingGestureRecognizer: UIGestureRecognizer) -> Bool {
        preventingGestureRecognizer is UIPanGestureRecognizer
            && preventingGestureRecognizer.view is UIScrollView
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        guard touch == nil, let first = touches.first else { return }
        touch = first
        start = first.location(in: nil)
        onChange(.zero)
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) {
        guard let touch, touches.contains(touch) else { return }
        let point = touch.location(in: nil)
        onChange(CGSize(width: point.x - start.x, height: point.y - start.y))
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
        guard let touch, touches.contains(touch) else { return }
        state = .failed
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) {
        guard let touch, touches.contains(touch) else { return }
        state = .failed
    }

    override func reset() {
        super.reset()
        guard touch != nil else { return }
        touch = nil
        onChange(nil)
    }
}

extension Color {
    /// Perceptual luminance test for colors that carry a real value: a page's
    /// `theme-color`, a hex or CSS rgb string, a native UIColor. Non-RGB colors
    /// (materials, dynamic system colors that cannot be resolved) report
    /// `false`; the caller decides its own fallback for those.
    var isDarkBackground: Bool {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        guard UIColor(self).getRed(&red, green: &green, blue: &blue, alpha: &alpha) else {
            return false
        }
        return 0.2126 * red + 0.7152 * green + 0.0722 * blue < 0.5
    }

    /// The same color, nudged away from the page so the bar reads as its own
    /// surface: a touch darker on light colors, a touch lighter on dark ones.
    /// Nil when the color cannot be resolved.
    func nudgedForBar(by amount: CGFloat = 0.08) -> Color? {
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        guard UIColor(self).getRed(&red, green: &green, blue: &blue, alpha: &alpha) else {
            return nil
        }
        let luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue
        let target: CGFloat = luminance < 0.5 ? 1 : 0
        return Color(
            .sRGB,
            red: Double(red + (target - red) * amount),
            green: Double(green + (target - green) * amount),
            blue: Double(blue + (target - blue) * amount),
            opacity: Double(alpha)
        )
    }
}

/// The full-width call to action at the bottom of the onboarding: a capsule in
/// the brand colour with the liquid press.
struct PrimaryCapsuleButton: View {
    let titleKey: LocalizedStringKey
    let scheme: ColorScheme
    /// Replaces the accent fill and its text color, e.g. white over a picture.
    var fill: Color? = nil
    var foreground: Color? = nil
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(titleKey)
                .zenFont(17, weight: .semibold, design: .rounded)
                .foregroundStyle(foreground ?? Palette.onAccent(scheme))
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .padding(.horizontal, 20)
                .frame(maxWidth: .infinity)
                .frame(minHeight: 56)
                .modifier(DomedFill(shape: Capsule(style: .continuous), scheme: scheme, fill: fill ?? Palette.accent(scheme)))
                .contentShape(Capsule(style: .continuous))
        }
        .buttonStyle(LiquidPressButtonStyle())
    }
}
