import SwiftUI
import WebKit

/// A page beside the one on screen while the address bar is being swiped.
struct PeekingPage {
    let webView: WKWebView?
    let shot: UIImage?
    /// The page's own color, for what the web view does not paint.
    let color: UIColor
}

/// Shows the active page's web view. The web view belongs to the page, not to
/// this view: switching pages moves another live web view in, with its
/// scroll position, form text and running scripts untouched.
///
/// During a swipe the neighbours' live web views sit right beside it, past the
/// edges. The whole host follows the finger, so at the end of a swipe the next
/// page is already exactly where it belongs and nothing has to be swapped.
struct MiniBrowserRepresentable: UIViewRepresentable {
    var model: MiniBrowserModel
    /// The page is private and locked. Not read here: the host asks the lock
    /// itself (`isLocked`), the moment it locks. Passed so SwiftUI updates
    /// the host when the page is unlocked, which shows the site again.
    var locked = false
    /// Height of the floating chrome over the bottom of the page. The page's
    /// layout viewport is pushed up by this much, so its bottom-most content
    /// and fixed banners stay clear of the glass. Zero while the bar is away.
    var bottomClearance: CGFloat = 0
    /// Whether the page may be pulled to refresh right now. The reader, the
    /// address editor and the error panel take the pull away.
    var pullToRefreshAllowed = true
    var previous: PeekingPage?
    var next: PeekingPage?
    /// The current page's color while it is sliding; nil while it sits still.
    var slidingColor: UIColor?
    /// How far above the host the screen goes on: each sliding page brings its
    /// color for the status bar along.
    var topOverflow: CGFloat = 0
    /// The same for the current page, which loses the strip on its way into
    /// its card: a card is the page alone.
    var currentTopOverflow: CGFloat = 0
    /// Rounded like the screen while the page slides off towards a new one.
    var cornerRadius: CGFloat = 0
    /// While the page flies as a card, with no strip above it, the host
    /// clips its own top corners to this curve.
    var topCornerRadius: CGFloat = 0
    var clipsTop = false

    func makeUIView(context: Context) -> PageHostView {
        PageHostView()
    }

    func updateUIView(_ host: PageHostView, context: Context) {
        // Read again on every lock, without waiting for SwiftUI.
        host.isLocked = { [weak model] in
            PrivateTabLock.shared.isLocked(page: model?.privateLockID)
        }
        host.show(
            current: model.webView,
            previous: previous,
            next: next,
            slidingColor: slidingColor,
            topOverflow: topOverflow
        )
        // Carried by the SwiftUI animation that changed it, so the corners
        // round, and the strip goes, in step with the page shrinking into its card.
        if #available(iOS 18.0, *) {
            context.animate {
                host.setCornerRadius(cornerRadius)
                host.setTopClip(clipsTop ? topCornerRadius : nil)
                host.setCurrentTopOverflow(currentTopOverflow)
            }
        } else {
            host.setCornerRadius(cornerRadius)
            host.setTopClip(clipsTop ? topCornerRadius : nil)
            host.setCurrentTopOverflow(currentTopOverflow)
        }
        for peek in [previous, next] {
            let view = peek?.webView as? MiniBrowserWebView
            view?.setBottomClearance(bottomClearance)
            view?.setPullToRefreshAllowed(pullToRefreshAllowed)
        }
        guard let webView = model.webView as? MiniBrowserWebView else { return }
        // The page lays out at `width / zoom`: a new width (the phone turned,
        // the window resized) has to reach the zoom, and it is only known once
        // the web views have been laid out.
        host.pageWidthDidChange = { [weak model] width in
            model?.pageWidthDidChange(width)
        }
        if !webView.isUserInteractionEnabled {
            webView.isUserInteractionEnabled = true
        }
        webView.setBottomClearance(bottomClearance)
        webView.setPullToRefreshAllowed(pullToRefreshAllowed)
        model.applyWebpagePreferences()
        model.applyPageZoom()
    }

    static func dismantleUIView(_ host: PageHostView, coordinator: ()) {
        host.isLocked = nil
        host.show(current: nil, previous: nil, next: nil, slidingColor: nil, topOverflow: 0)
        host.setCornerRadius(0)
        host.setTopClip(nil)
        host.setCurrentTopOverflow(0)
    }
}

/// Holds the web view on screen and, during a swipe, its neighbours. All of
/// them are direct subviews: finishing a swipe only changes frames, so the
/// incoming page never leaves the view tree and cannot flash.
final class PageHostView: UIView {
    /// Space between two pages while they slide past each other.
    static let pageGap: CGFloat = 12

    private var current: WKWebView?
    private var previousPeek: PeekingPage?
    private var nextPeek: PeekingPage?
    private let previousShot = UIImageView()
    private let nextShot = UIImageView()
    /// Each page's color, from the top of the screen to the bottom. A page is
    /// a whole screen while it slides, not just the part the web view fills.
    private let currentBacking = UIView()
    private let previousBacking = UIView()
    private let nextBacking = UIView()
    private var topOverflow: CGFloat = 0
    private var currentTopOverflow: CGFloat = 0
    /// Told the width the page's web views were last laid out at, once it has
    /// changed. The page's zoom lays the document out at `width / zoom`, so a
    /// rotation or a resize asks the model for it again.
    var pageWidthDidChange: ((CGFloat) -> Void)?
    private var laidOutWidth: CGFloat = 0
    /// Whether the page shown is a locked private one.
    var isLocked: (() -> Bool)?
    /// Over the page's own place only, never the rest of the browser: the
    /// dark of its cover, laid the moment the page locks. SwiftUI draws the
    /// cover itself on its next pass; this one is already there when the
    /// system takes the app switcher's picture as the app leaves.
    private let lockCover = UIView()
    private var lockObserver: NSObjectProtocol?

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = false
        lockCover.backgroundColor = UIColor(Palette.background(.dark))
        lockCover.isHidden = true
        lockCover.isUserInteractionEnabled = false
        lockObserver = NotificationCenter.default.addObserver(
            forName: PrivateTabLock.didLock, object: nil, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.applyLock() }
        }
        for backing in [currentBacking, previousBacking, nextBacking] {
            backing.isHidden = true
            addSubview(backing)
        }
        for shot in [previousShot, nextShot] {
            shot.contentMode = .scaleAspectFill
            shot.clipsToBounds = true
            shot.isHidden = true
            addSubview(shot)
        }
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("init(coder:) is not used") }

    deinit {
        if let lockObserver { NotificationCenter.default.removeObserver(lockObserver) }
    }

    /// Hides the site of a locked page, or shows it again once unlocked.
    private func applyLock() {
        let locked = current != nil && (isLocked?() ?? false)
        current?.isHidden = locked
        lockCover.isHidden = !locked
        if locked {
            if lockCover.superview !== self { addSubview(lockCover) }
            bringSubviewToFront(lockCover)
            lockCover.frame = Self.screen(bounds, overflow: currentTopOverflow)
        }
    }

    func show(
        current: WKWebView?,
        previous: PeekingPage?,
        next: PeekingPage?,
        slidingColor: UIColor?,
        topOverflow: CGFloat
    ) {
        let wanted = [current, previous?.webView, next?.webView].compactMap { $0 }
        var released: [WKWebView] = []
        for case let view as WKWebView in subviews where !wanted.contains(where: { $0 === view }) {
            view.removeFromSuperview()
            // Hidden only while this host covered it; the next host decides.
            view.isHidden = false
            released.append(view)
        }
        for view in wanted where view.superview !== self {
            view.autoresizingMask = []
            addSubview(view)
        }
        self.current = current
        Self.hosts.add(self)
        // A web view can be wanted by two hosts for a moment: a link preview
        // that becomes a tab hands its live web view to the page's host, and
        // the card's host may update once more and take it back before it is
        // dismantled. Whatever this host lets go returns to a host that still
        // shows it, so the page never stays blank.
        for view in released where view.superview == nil {
            Self.hosts.allObjects
                .first { $0 !== self && $0.shows(view) }?
                .reattach(view)
        }
        previousPeek = previous
        nextPeek = next
        self.topOverflow = topOverflow
        currentBacking.backgroundColor = slidingColor
        currentBacking.isHidden = slidingColor == nil
        previousBacking.backgroundColor = previous?.color
        previousBacking.isHidden = previous == nil
        nextBacking.backgroundColor = next?.color
        nextBacking.isHidden = next == nil
        previousShot.image = previous?.shot
        nextShot.image = next?.shot
        previousShot.isHidden = previous?.shot == nil
        nextShot.isHidden = next?.shot == nil
        // A web view that was hidden for a lock and moved on shows again.
        for case let view as WKWebView in subviews where view !== current && view.isHidden {
            view.isHidden = false
        }
        applyLock()
        setNeedsLayout()
        layoutIfNeeded()
    }

    /// Every live host, so a released web view can find the one showing it.
    private static let hosts = NSHashTable<PageHostView>.weakObjects()

    private func shows(_ view: WKWebView) -> Bool {
        current === view || previousPeek?.webView === view || nextPeek?.webView === view
    }

    private func reattach(_ view: WKWebView) {
        view.autoresizingMask = []
        addSubview(view)
        // A page locked meanwhile keeps its site hidden here too.
        applyLock()
        setNeedsLayout()
        layoutIfNeeded()
    }

    /// The backing carries the top corners, which sit above the web view; the
    /// web view rounds only the bottom ones. It keeps masking at zero, so the
    /// corners can still animate on their way back to square.
    func setCornerRadius(_ radius: CGFloat) {
        currentBacking.layer.cornerRadius = radius
        currentBacking.layer.cornerCurve = .continuous
        lockCover.layer.cornerRadius = radius
        lockCover.layer.cornerCurve = .continuous
        current?.layer.cornerCurve = .continuous
        current?.layer.maskedCorners = [.layerMinXMaxYCorner, .layerMaxXMaxYCorner]
        current?.layer.masksToBounds = true
        current?.layer.cornerRadius = radius
    }

    /// A flying page has no strip above it, so the host rounds its top
    /// corners itself; nil lets the page and its neighbours reach past it again.
    func setTopClip(_ radius: CGFloat?) {
        layer.maskedCorners = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        layer.cornerCurve = .continuous
        layer.cornerRadius = radius ?? 0
        clipsToBounds = radius != nil
    }

    /// How far the current page's color reaches up into the status bar.
    /// Called inside the SwiftUI animation, so the strip shrinks with the page.
    func setCurrentTopOverflow(_ overflow: CGFloat) {
        guard overflow != currentTopOverflow else { return }
        currentTopOverflow = overflow
        currentBacking.frame = Self.screen(bounds, overflow: overflow)
        lockCover.frame = currentBacking.frame
    }

    private static func screen(_ bounds: CGRect, overflow: CGFloat) -> CGRect {
        CGRect(x: 0, y: -overflow, width: bounds.width, height: bounds.height + overflow)
    }

    /// How far each web view reaches up past the host: on iOS 26 a page runs
    /// on under the status bar, as in Safari, with its layout viewport kept
    /// below it. Earlier systems have no inset for that, so the page stops
    /// at the host's top and only its color goes on up.
    private var webViewOverflow: CGFloat {
        if #available(iOS 26.0, *) { return topOverflow }
        return 0
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let page = Self.screen(bounds, overflow: webViewOverflow)
        current?.frame = page
        let step = bounds.width + Self.pageGap
        previousPeek?.webView?.frame = page.offsetBy(dx: -step, dy: 0)
        nextPeek?.webView?.frame = page.offsetBy(dx: step, dy: 0)
        for view in [current, previousPeek?.webView, nextPeek?.webView] {
            (view as? MiniBrowserWebView)?.setTopClearance(webViewOverflow)
        }
        let screen = Self.screen(bounds, overflow: topOverflow)
        currentBacking.frame = Self.screen(bounds, overflow: currentTopOverflow)
        lockCover.frame = currentBacking.frame
        previousBacking.frame = screen.offsetBy(dx: -step, dy: 0)
        nextBacking.frame = screen.offsetBy(dx: step, dy: 0)
        // Under the live page, which paints over it once it has loaded. Sized
        // by its own proportions, so the picture is not cropped from the top.
        for (shot, dx) in [(previousShot, -step), (nextShot, step)] {
            let ratio = shot.image.map { $0.size.height / max($0.size.width, 1) } ?? 0
            shot.frame = CGRect(x: dx, y: 0, width: bounds.width, height: bounds.width * ratio)
        }
        // The web views now hold their new width: a page zoom is laid out
        // against it, so a rotation has to reach the page's model.
        if bounds.width > 0, abs(bounds.width - laidOutWidth) > 0.5 {
            laidOutWidth = bounds.width
            pageWidthDidChange?(bounds.width)
        }
    }
}

/// Tap catcher above the page while the menu is open. A plain UIKit view,
/// removed with the menu, so it cannot leave a SwiftUI gesture on the web view.
struct PageDismissScrim: UIViewRepresentable {
    var onTap: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onTap: onTap)
    }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        view.isAccessibilityElement = true
        view.accessibilityTraits = .button
        let tap = UITapGestureRecognizer(target: context.coordinator, action: #selector(Coordinator.tapped))
        view.addGestureRecognizer(tap)
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.onTap = onTap
    }

    final class Coordinator: NSObject {
        var onTap: () -> Void

        init(onTap: @escaping () -> Void) {
            self.onTap = onTap
        }

        @objc func tapped() {
            onTap()
        }
    }
}

/// The touch surface of the minimized address pill. UIKit, like
/// `PageDismissScrim`: a SwiftUI gesture over the web view let a long press
/// reach the page behind the pill. This view owns every touch that starts on
/// it, reports the press so the pill can give under the finger, and counts
/// only a short press as a tap. Held longer, the press lets go and does
/// nothing, so a long press is never a tap and never the page's either.
struct PillPressTarget: UIViewRepresentable {
    /// Longer than this, a press is no tap.
    static let tapLimit: CFTimeInterval = 0.55
    /// How far the finger may wander past the edge before the press lets go.
    static let slop: CGFloat = 24

    var onPressChange: (Bool) -> Void
    var onTap: () -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(onPressChange: onPressChange, onTap: onTap)
    }

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        view.isExclusiveTouch = true
        let press = UILongPressGestureRecognizer(
            target: context.coordinator, action: #selector(Coordinator.pressed(_:))
        )
        press.minimumPressDuration = 0
        press.allowableMovement = .greatestFiniteMagnitude
        press.cancelsTouchesInView = true
        view.addGestureRecognizer(press)
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.onPressChange = onPressChange
        context.coordinator.onTap = onTap
    }

    static func dismantleUIView(_ uiView: UIView, coordinator: Coordinator) {
        coordinator.cancel()
    }

    final class Coordinator: NSObject {
        var onPressChange: (Bool) -> Void
        var onTap: () -> Void
        private var startedAt: CFTimeInterval = 0
        /// Still a candidate for a tap: short enough and on the pill.
        private var live = false
        private var timeout: DispatchWorkItem?

        init(onPressChange: @escaping (Bool) -> Void, onTap: @escaping () -> Void) {
            self.onPressChange = onPressChange
            self.onTap = onTap
        }

        @objc func pressed(_ recognizer: UILongPressGestureRecognizer) {
            guard let view = recognizer.view else { return }
            switch recognizer.state {
            case .began:
                startedAt = CACurrentMediaTime()
                setLive(true)
                let work = DispatchWorkItem { [weak self] in self?.setLive(false) }
                timeout = work
                DispatchQueue.main.asyncAfter(deadline: .now() + PillPressTarget.tapLimit, execute: work)
            case .changed:
                let inside = view.bounds
                    .insetBy(dx: -PillPressTarget.slop, dy: -PillPressTarget.slop)
                    .contains(recognizer.location(in: view))
                if !inside { setLive(false) }
            case .ended:
                let tapped = live && CACurrentMediaTime() - startedAt <= PillPressTarget.tapLimit
                cancel()
                if tapped { onTap() }
            default:
                cancel()
            }
        }

        func cancel() {
            timeout?.cancel()
            timeout = nil
            setLive(false)
        }

        private func setLive(_ value: Bool) {
            guard live != value else { return }
            live = value
            onPressChange(value)
        }
    }
}

// MARK: - Color Parsing Helpers

extension Color {
    init?(hex: String) {
        var hexSanitized = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        hexSanitized = hexSanitized.replacingOccurrences(of: "#", with: "")

        var rgb: UInt64 = 0
        guard Scanner(string: hexSanitized).scanHexInt64(&rgb) else { return nil }

        let length = hexSanitized.count
        guard length == 6 || length == 8 || length == 3 else { return nil }

        if length == 6 {
            let r = Double((rgb & 0xFF0000) >> 16) / 255.0
            let g = Double((rgb & 0x00FF00) >> 8) / 255.0
            let b = Double(rgb & 0x0000FF) / 255.0
            self.init(red: r, green: g, blue: b)
        } else if length == 8 {
            let r = Double((rgb & 0xFF000000) >> 24) / 255.0
            let g = Double((rgb & 0x00FF0000) >> 16) / 255.0
            let b = Double((rgb & 0x0000FF00) >> 8) / 255.0
            let a = Double(rgb & 0x000000FF) / 255.0
            self.init(red: r, green: g, blue: b, opacity: a)
        } else {
            let r = Double((rgb & 0xF00) >> 8) / 15.0
            let g = Double((rgb & 0x0F0) >> 4) / 15.0
            let b = Double(rgb & 0x00F) / 15.0
            self.init(red: r, green: g, blue: b)
        }
    }

    init?(cssRGB: String) {
        let pattern = "rgba?\\(\\s*([0-9.]+)\\s*,\\s*([0-9.]+)\\s*,\\s*([0-9.]+)(?:\\s*,\\s*([0-9.]+))?\\s*\\)"
        guard let regex = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
              let match = regex.firstMatch(in: cssRGB, options: [], range: NSRange(location: 0, length: cssRGB.utf16.count)) else {
            return nil
        }
        guard let rRange = Range(match.range(at: 1), in: cssRGB),
              let gRange = Range(match.range(at: 2), in: cssRGB),
              let bRange = Range(match.range(at: 3), in: cssRGB),
              let r = Double(cssRGB[rRange]),
              let g = Double(cssRGB[gRange]),
              let b = Double(cssRGB[bRange]) else {
            return nil
        }
        var a = 1.0
        if match.numberOfRanges > 4, let aRange = Range(match.range(at: 4), in: cssRGB), let parsedA = Double(cssRGB[aRange]) {
            a = parsedA
        }
        self.init(red: r / 255.0, green: g / 255.0, blue: b / 255.0, opacity: a)
    }
}

/// A dock button with a long-press menu, as UIKit's own `UIButton` with a
/// menu (Safari's tab button): a tap is its action, a hold opens the menu with
/// the system's timing and haptic. SwiftUI's `Menu` with a primary action sat
/// behind the dock's swipe gesture: it took too long and gave no haptic.
struct DockMenuButton: UIViewRepresentable {
    var systemImage: String
    var pointSize: CGFloat
    var ink: Color
    var accessibilityLabel: String
    var menuTitle: String
    var menuImage: String
    var menuEnabled: Bool
    var onTap: () -> Void
    var onMenuAction: () -> Void

    func makeUIView(context: Context) -> UIButton {
        let button = UIButton(configuration: .plain())
        button.showsMenuAsPrimaryAction = false
        button.setContentHuggingPriority(.defaultLow, for: .horizontal)
        button.setContentHuggingPriority(.defaultLow, for: .vertical)
        button.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        button.setContentCompressionResistancePriority(.defaultLow, for: .vertical)
        update(button)
        return button
    }

    func updateUIView(_ button: UIButton, context: Context) {
        update(button)
    }

    private func update(_ button: UIButton) {
        var configuration = button.configuration ?? .plain()
        configuration.image = UIImage(systemName: systemImage)
        configuration.preferredSymbolConfigurationForImage = UIImage.SymbolConfiguration(
            pointSize: pointSize, weight: .semibold
        )
        configuration.baseForegroundColor = UIColor(ink)
        configuration.contentInsets = .zero
        button.configuration = configuration
        button.accessibilityLabel = accessibilityLabel

        let tap = onTap
        let menuAction = onMenuAction
        // Replacing the action keeps the button; only its closure changes.
        button.removeAction(identifiedBy: .init("dock.tap"), for: .primaryActionTriggered)
        button.addAction(UIAction(identifier: .init("dock.tap")) { _ in tap() }, for: .primaryActionTriggered)
        // Off, a hold opens nothing at all rather than a menu of one dead item.
        button.menu = menuEnabled ? UIMenu(children: [
            UIAction(
                title: menuTitle,
                image: UIImage(systemName: menuImage),
                attributes: .destructive
            ) { _ in menuAction() },
        ]) : nil
    }
}
