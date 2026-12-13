import LocalAuthentication
import Observation
import SwiftUI
import UIKit

/// Keeps private tabs behind Face ID when "Lock with Face ID" is on.
///
/// An unlock opens one private tab while it is in front, and nothing else.
/// Leaving it locks it again at once: the tab switcher, a swipe to another
/// tab, or the app leaving the screen even for a moment. A tab made private
/// right here, or opened from the one in front, is open while it stays in
/// front: the one who made it is holding the phone.
///
/// Off by default. The system asks whether Tara Browser may use Face ID the first
/// time `authenticate` runs, and that only happens once the setting is
/// turned on, never before.
@MainActor
@Observable
final class PrivateTabLock {
    static let shared = PrivateTabLock()

    /// The setting. Written only after the person proved it is them.
    private(set) var isEnabled: Bool
    /// The private website data of the tab that is open now, and of a tab
    /// opened from it that has not come to the front yet.
    private(set) var unlockedIDs: Set<UUID> = []
    /// A system prompt is up: the app resigning for it is not leaving.
    private(set) var isAuthenticating = false
    /// Counts the locks, so a page asks for Face ID by itself once each time
    /// it comes to the front, not again after a cancelled prompt.
    private(set) var lockCount = 0
    /// "Unlock manually": Face ID never comes up by itself, only from the
    /// cover's Unlock button. Off, a locked tab in front asks right away.
    private(set) var unlocksManually: Bool

    /// Posted on every lock, right as it happens: the page on screen hides
    /// its site at once (`PageHostView`), before SwiftUI has drawn the cover,
    /// and the open pages stop the private ones' sound.
    static let didLock = Notification.Name("PrivateTabLock.didLock")
    /// Posted when the setting is turned off: no page is locked any more.
    static let didTurnOff = Notification.Name("PrivateTabLock.didTurnOff")

    private let preferences: PreferencesStoring
    /// The prompt that is up, so leaving the app can call it off: a prompt
    /// left hanging would keep every later unlock from asking.
    @ObservationIgnored private var authentication: LAContext?
    /// Face ID's own sheet can make the app resign once more just after its
    /// answer came. That one resign, within a moment, is still the prompt;
    /// any later one is leaving.
    @ObservationIgnored private var promptResignUntil = Date.distantPast
    /// The app already locked on its way out; the scene and the app each
    /// say so, and one lock is enough.
    @ObservationIgnored private var lockedOnResign = false
    /// Counts the app coming back to active, to tell the prompt's own late
    /// resign (always followed by one) from the person leaving (never).
    @ObservationIgnored private var activations = 0
    /// The prompt that is up is for opening a page, not for the setting:
    /// leaving that page calls it off.
    @ObservationIgnored private var promptOpensPage = false

    init(preferences: PreferencesStoring = AppServices.preferences) {
        self.preferences = preferences
        isEnabled = preferences.bool(PreferenceKeys.lockPrivateTabs, scope: .standard)
        unlocksManually = preferences.bool(PreferenceKeys.unlockPrivateTabsManually, scope: .standard)
        let center = NotificationCenter.default
        // Resigning, not only the background: the app switcher, Control
        // Center or a call over the app lock it as well. The scene says so
        // first, the app right after; whichever comes first locks.
        for name in [UIScene.willDeactivateNotification, UIApplication.willResignActiveNotification] {
            center.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.appWillResign() }
            }
        }
        center.addObserver(forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.appDidEnterBackground() }
        }
        center.addObserver(forName: UIApplication.didBecomeActiveNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                self?.lockedOnResign = false
                self?.activations += 1
            }
        }
    }

    private func appWillResign() {
        // A prompt only runs for a page already behind its cover, and the
        // prompt itself makes the app resign: that is not leaving.
        if isAuthenticating || lockedOnResign { return }
        if Date() < promptResignUntil {
            promptResignUntil = .distantPast
            // Likely the prompt's own; if the app does not come straight
            // back, it was the person leaving after all.
            let seen = activations
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { [weak self] in
                guard let self, self.activations == seen,
                      UIApplication.shared.applicationState != .active else { return }
                self.lockedOnResign = true
                self.lock()
            }
            return
        }
        lockedOnResign = true
        lock()
    }

    private func appDidEnterBackground() {
        // Really gone: a prompt still up is called off, and everything locks.
        authentication?.invalidate()
        lock()
    }

    /// Only asks less, never opens anything: no Face ID needed to change it.
    func setUnlocksManually(_ on: Bool) {
        unlocksManually = on
        preferences.setBool(on, PreferenceKeys.unlockPrivateTabsManually, scope: .standard)
    }

    /// Whether a page with this private data must stay covered.
    func isLocked(privateDataID: UUID?) -> Bool {
        guard isEnabled, let id = privateDataID else { return false }
        return !unlockedIDs.contains(id)
    }

    /// A tab was made private here, or opened from the open one: it comes to
    /// the front open.
    func didOpenPrivately(_ id: UUID, from opener: UUID? = nil) {
        guard isEnabled else { return }
        if let opener, isLocked(privateDataID: opener) { return }
        unlockedIDs.insert(id)
    }

    /// Another page came to the front: the open one locks again, unless it
    /// is that page itself.
    func frontPageChanged(to id: UUID?) {
        // Another page in front: a prompt for the one before goes.
        cancelUnlockPrompt()
        guard isEnabled, !unlockedIDs.isEmpty else { return }
        if let id, unlockedIDs.contains(id) {
            unlockedIDs = [id]
            // The page left behind locked: whatever it plays stops too.
            NotificationCenter.default.post(name: Self.didLock, object: self)
        } else {
            lock()
        }
    }

    func lock() {
        guard isEnabled else { return }
        cancelUnlockPrompt()
        lockCount += 1
        unlockedIDs = []
        NotificationCenter.default.post(name: Self.didLock, object: self)
    }

    /// Asks for Face ID, with the device passcode as the system's way back,
    /// and opens the page with this private data.
    @discardableResult
    func unlock(_ id: UUID?) async -> Bool {
        guard isEnabled, let id else { return true }
        if unlockedIDs.contains(id) { return true }
        let generation = lockCount
        let ok = await authenticate(reason: String(localized: "private_lock.reason.unlock"), opensPage: true)
        // The app left while Face ID was up: that lock stands.
        guard ok, lockCount == generation else { return false }
        unlockedIDs = [id]
        return true
    }

    /// Turns the lock on or off. Both ways need the owner: on, so the first
    /// Face ID question comes with the person's own tap; off, so nobody
    /// holding the phone can switch it away.
    @discardableResult
    func setEnabled(_ on: Bool) async -> Bool {
        guard on != isEnabled else { return true }
        // The passcode was removed since: there is nothing left to check the
        // owner with, so turning it off cannot ask and need not.
        if !on, !isAvailable {
            isEnabled = false
            unlockedIDs = []
            lockCount += 1
            preferences.setBool(false, PreferenceKeys.lockPrivateTabs, scope: .standard)
            NotificationCenter.default.post(name: Self.didTurnOff, object: self)
            return true
        }
        let reason = String(localized: on ? "private_lock.reason.enable" : "private_lock.reason.disable")
        guard await authenticate(reason: reason) else { return false }
        isEnabled = on
        unlockedIDs = []
        // A fresh lock: the page in front asks for Face ID by itself again.
        lockCount += 1
        preferences.setBool(on, PreferenceKeys.lockPrivateTabs, scope: .standard)
        // On: the private tabs open now lock as any lock does, sound and
        // all. Off: what the lock held back may play again.
        NotificationCenter.default.post(name: on ? Self.didLock : Self.didTurnOff, object: self)
        return true
    }

    /// Whether the device can check its owner at all: a passcode is set.
    var isAvailable: Bool {
        LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
    }

    /// The name of what unlocks: Face ID, Touch ID, Optic ID, or the passcode.
    /// Reading it never asks the person anything.
    var methodName: String {
        let context = LAContext()
        _ = context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
        switch context.biometryType {
        case .faceID: return "Face ID"
        case .touchID: return "Touch ID"
        case .opticID: return "Optic ID"
        default: return String(localized: "private_lock.passcode")
        }
    }

    /// The page the prompt was for is no longer in front (the tab switcher,
    /// another tab): the prompt goes at once. One for the setting stays.
    func cancelUnlockPrompt() {
        guard isAuthenticating, promptOpensPage else { return }
        authentication?.invalidate()
    }

    private func authenticate(reason: String, opensPage: Bool = false) async -> Bool {
        // A prompt already up stays the only one, and keeps what it is for.
        guard !isAuthenticating else { return false }
        let context = LAContext()
        authentication = context
        isAuthenticating = true
        promptOpensPage = opensPage
        defer {
            isAuthenticating = false
            promptOpensPage = false
            authentication = nil
            promptResignUntil = Date().addingTimeInterval(1)
        }
        do {
            return try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)
        } catch {
            return false
        }
    }
}

/// What the browser does for the lock as things change: the tab switcher or
/// another page in front locks the open one, and a locked page in front asks
/// for Face ID by itself once each time it comes there.
///
/// Nothing here runs while the page is on its way to or from its card: the
/// tab switcher locks the page once it has landed there, and a page that
/// locked while moving is tidied up once it is back at rest. A lock in the
/// middle of a move must never leave that move half done.
struct PrivateLockEvents: ViewModifier {
    let autoUnlockKey: String?
    /// The tab switcher is up and nothing is moving to or from it.
    let overviewSettled: Bool
    /// The tab switcher is up or on its way.
    let showOverview: Bool
    let onAutoUnlock: (String) async -> Void
    let activePageID: String?
    /// The page in front is locked and at rest.
    let lockedAtRest: Bool
    let dialogCount: Int
    let onLocked: () -> Void
    let frontPrivateDataID: () -> UUID?
    let scenePhase: ScenePhase
    /// Back in the app, for anything left half done on the way out.
    let onBecameActive: () -> Void

    func body(content: Content) -> some View {
        content
            .task(id: autoUnlockKey) {
                guard let key = autoUnlockKey else { return }
                // The card has just grown into the page: Face ID comes after.
                try? await Task.sleep(for: .milliseconds(250))
                guard !Task.isCancelled else { return }
                await onAutoUnlock(key)
            }
            .onChange(of: scenePhase) { _, phase in
                if phase == .active { onBecameActive() }
            }
            .onChange(of: showOverview) { _, shown in
                // On the way to the tab switcher: a prompt for the page goes.
                if shown { PrivateTabLock.shared.cancelUnlockPrompt() }
            }
            .onChange(of: overviewSettled) { _, settled in
                // Landed in the tab switcher: the private page is locked.
                if settled { PrivateTabLock.shared.lock() }
            }
            .onChange(of: activePageID) { _, _ in
                PrivateTabLock.shared.frontPageChanged(to: frontPrivateDataID())
            }
            .onChange(of: lockedAtRest, initial: true) { _, locked in
                if locked { onLocked() }
            }
            .onChange(of: dialogCount) { _, count in
                // A locked page that asks something gets no answer box.
                if lockedAtRest, count > 0 { onLocked() }
            }
    }
}


/// A locked private page: its card's cover grown to the page, eyes and name
/// exactly where the card has them, and below them the button that asks for
/// Face ID: after a cancelled prompt, and always with "Unlock manually".
struct LockedPageCover: View {
    let method: String
    /// False while the page flies to or from its card.
    var showsButton = true
    let onUnlock: () -> Void

    var body: some View {
        PrivatePageCover()
            .accessibilityHidden(true)
            .overlay {
                GeometryReader { geometry in
                    // The cover's eyes and name are drawn at a card's width
                    // and scaled up; the button sits just below them.
                    let scale = geometry.size.width / 276
                    Button(action: onUnlock) {
                        Text("private_lock.unlock \(method)")
                            .zenFont(16, weight: .semibold, design: .rounded)
                            .foregroundStyle(.white)
                            .padding(.horizontal, 20)
                            .padding(.vertical, 11)
                            .background(Color.white.opacity(0.14), in: Capsule())
                    }
                    .buttonStyle(.plain)
                    .position(x: geometry.size.width / 2, y: geometry.size.height / 2 + 34 * scale + 44)
                    .opacity(showsButton ? 1 : 0)
                    .allowsHitTesting(showsButton)
                }
            }
            .environment(\.colorScheme, .dark)
    }
}
