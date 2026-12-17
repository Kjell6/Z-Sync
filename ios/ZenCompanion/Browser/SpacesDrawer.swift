import SwiftUI
import UIKit

// The browser is the app's screen; the spaces lie behind it on the right.
// Opening the spaces slides the browser to the left as a card, darker the
// further it goes, until a strip of it stays at the leading edge.
//
// The spaces open only from the open pages' overview: from the grip on its
// right edge, or by swiping on past its last card. They close with a tap or
// a drag on the strip of browser that stays, or by swiping right on the
// first space.

/// The drawer's motion as plain numbers, so it can be tested without a view.
///
/// Positions are a fraction of the travel: 0 is closed (the browser covers
/// the screen), 1 is open. Translations and velocities are in points and
/// points per second, positive toward open.
enum DrawerMotion {
    /// Share of the width the browser moves aside.
    static let widthShare: CGFloat = 0.88
    /// On a wide screen the spaces do not need more than this.
    static let maxTravel: CGFloat = 560
    /// A flick at least this fast decides the direction on its own.
    static let flickVelocity: CGFloat = 400
    /// A slow release changes state once the drawer is this far along.
    static let commitFraction: CGFloat = 0.35
    /// A horizontal drag that starts this close to the drawer's inner edge is
    /// the drawer's close gesture, never the space pager's.
    static let closeEdgeZone: CGFloat = 30
    /// A drag that runs this far past the first space's end closes the drawer
    /// when the finger lifts, even short of `commitFraction`.
    static let overswipeDistance: CGFloat = 60

    /// How far the browser moves aside on a screen this wide. Full screen the
    /// spaces take the whole width, with no share of it and no cap, so no
    /// strip of the browser stays at the leading edge.
    ///
    /// `width` is the safe area's width. `sideInsets` are its leading and
    /// trailing insets together: in landscape the sensor housing keeps them
    /// on both sides. The card is the whole window, insets included, so full
    /// screen it travels that much further, or its edge stays in view.
    /// `trailingInset` is the part of the card past the safe area on the
    /// trailing side: the card travels that much further to leave the same
    /// strip of browser as it would inside the safe area.
    static func travel(
        forWidth width: CGFloat, fullScreen: Bool = false, sideInsets: CGFloat = 0,
        trailingInset: CGFloat = 0
    ) -> CGFloat {
        guard width > 0 else { return 0 }
        guard fullScreen else { return min(width * widthShare, maxTravel) + max(0, trailingInset) }
        return width + max(0, sideInsets)
    }

    /// Where the drawer stands with the finger this far from where it rested.
    static func progress(restingOpen: Bool, translation: CGFloat, travel: CGFloat) -> CGFloat {
        guard travel > 0 else { return restingOpen ? 1 : 0 }
        let start: CGFloat = restingOpen ? 1 : 0
        return min(1, max(0, start + translation / travel))
    }

    /// Whether the drawer comes to rest open once the finger lets go.
    static func settlesOpen(restingOpen: Bool, progress: CGFloat, velocity: CGFloat) -> Bool {
        if abs(velocity) >= flickVelocity { return velocity > 0 }
        return restingOpen ? progress > 1 - commitFraction : progress > commitFraction
    }

    /// Whether a drag that starts at `x` is in the drawer's close edge zone:
    /// the band just inside `innerEdge`, the edge next to the strip of
    /// browser that stays visible. A zero `innerEdge` means no drawer to
    /// close from.
    static func startsInCloseEdgeZone(x: CGFloat, innerEdge: CGFloat) -> Bool {
        guard innerEdge > 0 else { return false }
        return x >= innerEdge && x <= innerEdge + closeEdgeZone
    }

    /// Whether letting go of a drag past the first space closes the drawer.
    /// `overscroll` is how far the drag went past the pager's end toward
    /// closing; `velocity` is positive toward open, as everywhere here. A
    /// flick decides on its own, like everywhere else.
    static func overswipeCloses(overscroll: CGFloat, velocity: CGFloat) -> Bool {
        if abs(velocity) >= flickVelocity { return velocity < 0 }
        return overscroll >= overswipeDistance
    }

    /// The finger's speed as the spring's starting speed, in travels per
    /// second. Only speed toward the target carries over, and never so much
    /// that the card shoots off in a jolt.
    static func startVelocity(velocity: CGFloat, travel: CGFloat, towardOpen: Bool) -> CGFloat {
        guard travel > 0 else { return 0 }
        let travels = velocity / travel
        return towardOpen ? min(max(travels, 0), 8) : min(max(travels, -8), 0)
    }

    /// Like Lens: a soft glide of about half a second, with no overshoot.
    static let springResponse: Double = 0.5

    /// A critically damped spring, worked out for any moment: where the
    /// drawer stands `time` seconds after it left `start` at `velocity`
    /// (travels per second) for `target`, and how fast it moves there.
    static func spring(
        start: CGFloat, velocity: CGFloat, target: CGFloat, time: Double
    ) -> (position: CGFloat, velocity: CGFloat) {
        let omega = 2 * Double.pi / springResponse
        let x0 = Double(start - target)
        let v0 = Double(velocity)
        let decay = exp(-omega * time)
        let x = (x0 + (v0 + omega * x0) * time) * decay
        let v = (v0 - omega * (v0 + omega * x0) * time) * decay
        return (target + CGFloat(x), CGFloat(v))
    }

    /// Close enough to rest that the last step is not seen.
    static func isAtRest(position: CGFloat, velocity: CGFloat, target: CGFloat) -> Bool {
        abs(position - target) < 0.0005 && abs(velocity) < 0.01
    }

    /// One frame of the glide to rest: where the drawer stands `time`
    /// seconds in, and whether it has arrived. A fast flick close to the
    /// target would carry the spring past it once; the glide ends on the
    /// target instead, so the card never swings beyond it.
    static func glide(
        start: CGFloat, velocity: CGFloat, target: CGFloat, time: Double
    ) -> (position: CGFloat, arrived: Bool) {
        let step = spring(start: start, velocity: velocity, target: target, time: time)
        let passed = (target - step.position) * (target - start) <= 0
        if passed || isAtRest(position: step.position, velocity: step.velocity, target: target) {
            return (target, true)
        }
        return (step.position, false)
    }
}

/// The drawer's state. One per browser screen, shared through the
/// environment with the overview and the browser's chrome.
@MainActor
@Observable
final class SpacesDrawer {
    /// Where the drawer rests: open shows the spaces.
    private(set) var isOpen: Bool
    /// Where it stands right now, 0 closed to 1 open, finger or animation.
    private(set) var progress: CGFloat
    /// A finger moves it.
    private(set) var isTracking = false
    /// Goes up by one each time a page opens from the spaces: the browser
    /// leaves its overview for that page while the drawer closes over it.
    private(set) var pageRequests = 0

    /// Points for the whole way; the host keeps it in line with its layout.
    /// Read by gestures only, never by a view's body, so setting it from a
    /// layout pass updates nothing.
    @ObservationIgnored var travel: CGFloat = 320
    /// Reduce Motion: a short ease instead of the spring.
    @ObservationIgnored var reduceMotion = false
    /// Moves the drawer frame by frame once the finger lets go.
    @ObservationIgnored private let ticker = DrawerTicker()
    /// Where a release would take the drawer right now, while a finger
    /// moves it: a tick marks each time that changes.
    @ObservationIgnored private var releaseOpens: Bool?
    @ObservationIgnored private let selection = UISelectionFeedbackGenerator()

    init(isOpen: Bool = false) {
        self.isOpen = isOpen
        progress = isOpen ? 1 : 0
    }

    /// The finger is `translation` points from where the drawer rested,
    /// positive toward open.
    func track(_ translation: CGFloat) {
        // The finger takes over from a glide still under way, where it is.
        ticker.stop()
        if !isTracking {
            releaseOpens = isOpen
            selection.prepare()
        }
        isTracking = true
        progress = DrawerMotion.progress(restingOpen: isOpen, translation: translation, travel: travel)
        // A tick as the drag passes the point where letting go changes sides.
        let opens = DrawerMotion.settlesOpen(restingOpen: isOpen, progress: progress, velocity: 0)
        if opens != releaseOpens {
            releaseOpens = opens
            selection.selectionChanged()
        }
    }

    /// The finger lets go with this speed (points per second, positive
    /// toward open); the drawer goes on to rest open or closed. A drag that
    /// ran `overscroll` points past the first space still closes the drawer,
    /// short of the usual commit point.
    func endTracking(velocity: CGFloat, overscroll: CGFloat = 0) {
        guard isTracking else { return }
        var open = DrawerMotion.settlesOpen(restingOpen: isOpen, progress: progress, velocity: velocity)
        if open, DrawerMotion.overswipeCloses(overscroll: overscroll, velocity: velocity) {
            open = false
        }
        settle(open: open, velocity: velocity)
    }

    func open() { settle(open: true) }
    func close() { settle(open: false) }
    /// Put away at once, with no page asked for: what is under it shows.
    func closeQuietly() { settle(open: false, animated: false) }

    /// A page opened from the spaces: the browser shows it, and the drawer
    /// closes over the change. The cold start closes without the glide and
    /// without the tick: its page is simply there from the first frame.
    func showRequestedPage(animated: Bool = true) {
        pageRequests += 1
        if animated {
            close()
        } else {
            settle(open: false, animated: false)
        }
    }

    /// Goes to rest, frame by frame. Not a SwiftUI animation on purpose:
    /// the card holds the browser's UIKit views (its navigation stack, the
    /// web views), and an animation interrupted on them could leave the card
    /// drawn where the animation stopped while the drawer already rested
    /// elsewhere. Set on every frame, what is drawn is always the model.
    /// Without `animated` the drawer is simply put where it ends up.
    private func settle(open: Bool, velocity: CGFloat = 0, animated: Bool = true) {
        if animated, open != isOpen { UIImpactFeedbackGenerator(style: .soft).impactOccurred() }
        let target: CGFloat = open ? 1 : 0
        isOpen = open
        isTracking = false
        releaseOpens = nil
        let start = progress
        guard start != target else {
            ticker.stop()
            return
        }
        guard animated else {
            ticker.stop()
            progress = target
            return
        }
        let startVelocity = DrawerMotion.startVelocity(velocity: velocity, travel: travel, towardOpen: open)
        let reduceMotion = reduceMotion
        let began = CACurrentMediaTime()
        ticker.start { [weak self] now in
            guard let self else { return false }
            let time = max(0, now - began)
            if reduceMotion {
                // A short ease out, no travel to speak of.
                let fraction = min(1, time / 0.2)
                let eased = 1 - pow(1 - fraction, 3)
                self.progress = start + (target - start) * CGFloat(eased)
                return fraction < 1
            }
            let step = DrawerMotion.glide(start: start, velocity: startVelocity, target: target, time: time)
            self.progress = step.position
            return !step.arrived
        }
    }
}

/// Calls back once per display frame until the callback says to stop.
@MainActor
private final class DrawerTicker: NSObject {
    private var link: CADisplayLink?
    private var onFrame: ((CFTimeInterval) -> Bool)?

    func start(_ onFrame: @escaping (CFTimeInterval) -> Bool) {
        stop()
        self.onFrame = onFrame
        let link = CADisplayLink(target: self, selector: #selector(frame(_:)))
        link.preferredFrameRateRange = CAFrameRateRange(minimum: 60, maximum: 120, preferred: 120)
        link.add(to: .main, forMode: .common)
        self.link = link
    }

    func stop() {
        link?.invalidate()
        link = nil
        onFrame = nil
    }

    @objc private func frame(_ link: CADisplayLink) {
        guard let onFrame else { return stop() }
        if !onFrame(link.targetTimestamp) { stop() }
    }
}

private struct SpacesDrawerKey: EnvironmentKey {
    static let defaultValue: SpacesDrawer? = nil
}

extension EnvironmentValues {
    /// The drawer the browser sits on, if any.
    var spacesDrawer: SpacesDrawer? {
        get { self[SpacesDrawerKey.self] }
        set { self[SpacesDrawerKey.self] = newValue }
    }
}

// MARK: - Layers

/// The spaces behind the browser. They draw and take touches only while
/// they can be seen (VoiceOver: see `DrawerAccessibility`).
struct DrawerBackLayer: ViewModifier {
    let drawer: SpacesDrawer

    func body(content: Content) -> some View {
        content
            // Fully covered, they need not draw at all.
            .opacity(drawer.progress > 0 ? 1 : 0)
            .allowsHitTesting(drawer.isOpen)
    }
}

/// VoiceOver reaches only the layer that can be seen. Applied inside a
/// layer's NavigationStack where it has one (the spaces): from outside it,
/// the hiding does not reach the content UIKit hosts.
struct DrawerAccessibility: ViewModifier {
    let drawer: SpacesDrawer?
    /// The spaces (true) or the browser (false).
    let shownWhenOpen: Bool

    func body(content: Content) -> some View {
        if let drawer {
            let shown = drawer.isOpen == shownWhenOpen
            content
                // A covered layer gives up its children as a whole: an explicit
                // `accessibilityHidden` further in would otherwise win.
                .accessibilityElement(children: shown ? .contain : .ignore)
                .accessibilityHidden(!shown)
                // Hiding does not reach controls drawn in glass, so the layer
                // in front is also modal: VoiceOver stays inside it.
                .accessibilityAddTraits(shown ? .isModal : [])
                .accessibilityAction(.escape) { if drawer.isOpen { drawer.close() } }
        } else {
            content
        }
    }
}

/// The soft shadow along the card's edge, as its own shape behind the card:
/// a shadow on the card itself would have SwiftUI draw the whole browser a
/// second time, every frame of the slide.
struct DrawerCardShadow: View {
    let drawer: SpacesDrawer
    let travel: CGFloat

    var body: some View {
        let progress = drawer.progress
        RoundedRectangle(cornerRadius: DisplayCorners.radius, style: .continuous)
            .fill(Color.black)
            .shadow(color: .black.opacity(0.18), radius: 18, x: 4)
            .opacity(progress > 0.001 ? 1 : 0)
            .ignoresSafeArea()
            .offset(x: -travel * progress)
            .allowsHitTesting(false)
            .accessibilityHidden(true)
    }
}

/// The browser as a card: rounded like the display once it moves, darker
/// the further it goes (about half as bright once open, like Lens). While
/// open, the strip that stays brings the browser back with a tap or a drag.
struct DrawerCardLayer: ViewModifier {
    let drawer: SpacesDrawer
    let travel: CGFloat
    /// The spaces take the whole width: no strip of the browser stays, and
    /// the left edge handle brings it back instead.
    var fullScreen = false

    func body(content: Content) -> some View {
        let progress = drawer.progress
        let moving = progress > 0.001
        content
            .allowsHitTesting(!drawer.isOpen)
            .overlay {
                Color.black
                    .opacity(0.47 * Double(progress))
                    .ignoresSafeArea()
                    .allowsHitTesting(false)
            }
            .overlay {
                if drawer.isOpen, !fullScreen {
                    DrawerReturnStrip(drawer: drawer)
                }
            }
            // The page runs under the status bar, so the mask does too.
            .mask {
                RoundedRectangle(cornerRadius: moving ? DisplayCorners.radius : 0, style: .continuous)
                    .ignoresSafeArea()
            }
            .offset(x: -travel * progress)
    }
}

/// Covers the browser card while the spaces are open: a tap or a drag to
/// the right brings the browser back.
private struct DrawerReturnStrip: View {
    let drawer: SpacesDrawer
    @GestureState private var dragging = false

    var body: some View {
        Color.clear
            .contentShape(Rectangle())
            .ignoresSafeArea()
            .onTapGesture { drawer.close() }
            .gesture(
                DragGesture(minimumDistance: 8, coordinateSpace: .global)
                    .updating($dragging) { _, dragging, _ in dragging = true }
                    .onChanged { drawer.track(-max(0, $0.translation.width)) }
                    .onEnded { drawer.endTracking(velocity: -$0.velocity.width) }
            )
            .modifier(DrawerDragCancellation(drawer: drawer, dragging: dragging))
            .accessibilityElement()
            .accessibilityLabel(Text("Back to browser"))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { drawer.close() }
    }
}

/// The grip on the right edge of the open pages' overview. Tap it, or drag
/// it to the left: the overview follows the finger as a card.
struct DrawerGrip: View {
    let drawer: SpacesDrawer
    @GestureState private var dragging = false

    var body: some View {
        Capsule()
            .fill(Color.black.opacity(0.38))
            .overlay(Capsule().strokeBorder(Color.white.opacity(0.7), lineWidth: 1))
            .frame(width: 6, height: 56)
            .shadow(color: .black.opacity(0.12), radius: 2)
            .padding(.trailing, 5)
            // A target wider than the grip, still within the edge strip.
            .frame(width: 32, height: 120, alignment: .trailing)
            .contentShape(Rectangle())
            .onTapGesture { drawer.open() }
            .gesture(
                DragGesture(minimumDistance: 4, coordinateSpace: .global)
                    .updating($dragging) { _, dragging, _ in dragging = true }
                    .onChanged { drawer.track(max(0, -$0.translation.width)) }
                    .onEnded { drawer.endTracking(velocity: -$0.velocity.width) }
            )
            .modifier(DrawerDragCancellation(drawer: drawer, dragging: dragging))
            .opacity(1 - Double(drawer.progress) * 2)
            .allowsHitTesting(!drawer.isOpen)
            .accessibilityElement()
            .accessibilityLabel(Text("Show spaces"))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { drawer.open() }
    }
}

/// The grip on the left edge of spaces opened full screen: the mirrored
/// twin of `DrawerGrip`. Tap it, or drag it to the right, and the browser
/// comes back.
struct DrawerBackHandle: View {
    let drawer: SpacesDrawer

    var body: some View {
        // The progress is read here, in this small view, so the slide
        // rebuilds the handle and not the spaces.
        let shown = drawer.isOpen && drawer.progress > 0.999
        Capsule()
            .fill(Color.black.opacity(0.38))
            .overlay(Capsule().strokeBorder(Color.white.opacity(0.7), lineWidth: 1))
            .frame(width: 6, height: 56)
            .shadow(color: .black.opacity(0.12), radius: 2)
            .padding(.leading, 5)
            // The same target as the grip, mirrored: the grip's size, no more.
            .frame(width: 32, height: 120, alignment: .leading)
            .contentShape(Rectangle())
            .onTapGesture { drawer.close() }
            .gesture(
                DragGesture(minimumDistance: 4, coordinateSpace: .global)
                    .onChanged { value in
                        guard value.translation.width > 0 else { return }
                        drawer.track(-value.translation.width)
                    }
                    .onEnded { value in
                        // A drag that ends back to the left stays the pager's:
                        // it never tried to close.
                        guard value.translation.width > 0 else {
                            if drawer.isTracking { drawer.endTracking(velocity: 0) }
                            return
                        }
                        drawer.endTracking(velocity: -value.velocity.width)
                    }
            )
            .opacity(shown ? 1 : 0)
            .allowsHitTesting(shown)
            .accessibilityElement()
            .accessibilityLabel(Text("Back to browser"))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { drawer.close() }
            .accessibilityHidden(!shown)
    }
}

/// A SwiftUI drag the system cancels (a second finger, a sheet, the app
/// leaving the screen) never reports its end; only its gesture state resets.
/// Then the drawer goes to rest from where the finger left it, instead of
/// staying half way.
struct DrawerDragCancellation: ViewModifier {
    let drawer: SpacesDrawer
    let dragging: Bool

    func body(content: Content) -> some View {
        content.onChange(of: dragging) { _, dragging in
            if !dragging, drawer.isTracking { drawer.endTracking(velocity: 0) }
        }
    }
}

// MARK: - Closing from the spaces

extension View {
    /// A swipe to the right while `canClose` holds (the first space is on
    /// screen) brings the browser back with the finger. iOS 18 and later:
    /// before that, the strip of browser that stays closes the drawer.
    @ViewBuilder
    func drawerClosePan(_ drawer: SpacesDrawer, canClose: @escaping @MainActor () -> Bool) -> some View {
        if #available(iOS 18.0, *) {
            gesture(DrawerClosePan(drawer: drawer, canClose: canClose))
        } else {
            self
        }
    }
}

/// A UIKit pan, so it can start only for a swipe to the right and win over
/// the spaces pager's own pan at its first page.
@available(iOS 18.0, *)
private struct DrawerClosePan: UIGestureRecognizerRepresentable {
    let drawer: SpacesDrawer
    let canClose: @MainActor () -> Bool

    func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
        let pan = UIPanGestureRecognizer()
        pan.delegate = context.coordinator
        return pan
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator {
        Coordinator(drawer: drawer, canClose: { [drawer, canClose] in drawer.isOpen && canClose() })
    }

    func updateUIGestureRecognizer(_ recognizer: UIPanGestureRecognizer, context: Context) {
        context.coordinator.canClose = { [drawer, canClose] in drawer.isOpen && canClose() }
    }

    func handleUIGestureRecognizerAction(_ pan: UIPanGestureRecognizer, context: Context) {
        let dx = max(0, pan.translation(in: pan.view).x)
        switch pan.state {
        case .began, .changed: drawer.track(-dx)
        case .ended: drawer.endTracking(velocity: -pan.velocity(in: pan.view).x, overscroll: dx)
        case .cancelled, .failed: drawer.endTracking(velocity: 0)
        default: break
        }
    }

    @MainActor
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        let drawer: SpacesDrawer
        var canClose: @MainActor () -> Bool

        init(drawer: SpacesDrawer, canClose: @escaping @MainActor () -> Bool) {
            self.drawer = drawer
            self.canClose = canClose
        }

        func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
            guard let pan = gesture as? UIPanGestureRecognizer, drawer.isOpen else { return false }
            let velocity = pan.velocity(in: pan.view)
            let translation = pan.translation(in: pan.view)
            // Clearly horizontal; a vertical drag stays the list's.
            guard abs(velocity.x) > abs(velocity.y) else { return false }
            // The band along the drawer's inner edge is always the drawer's:
            // wherever it starts, a horizontal drag there closes the drawer
            // rather than paging the spaces.
            if let view = pan.view {
                let startX = pan.location(in: view).x - translation.x
                let innerEdge = view.bounds.width - drawer.travel
                if DrawerMotion.startsInCloseEdgeZone(x: startX, innerEdge: innerEdge) {
                    return true
                }
            }
            // Elsewhere it closes only over the first space, to the right.
            return velocity.x > 0 && velocity.x > abs(velocity.y) * 1.2 && canClose()
        }

        /// Only sideways scroll views (the spaces pager) wait for this pan
        /// to fail, so the pager does not bounce while the browser follows
        /// the finger. Vertical scrolling is left alone.
        func gestureRecognizer(
            _ gesture: UIGestureRecognizer,
            shouldBeRequiredToFailBy other: UIGestureRecognizer
        ) -> Bool {
            guard let scroll = other.view as? UIScrollView else { return false }
            return scroll.contentSize.width > scroll.bounds.width + 1
        }
    }
}
