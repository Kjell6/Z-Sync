import SwiftUI
import UIKit

enum Legal {
    static let supportEmail = "Support@Kjell.cc"
    static let publicPolicyURL = URL(string: "https://github.com/Kjell6/Tara-Browser/blob/main/docs/privacy.md")!
    static var supportURL: URL { URL(string: "mailto:\(supportEmail)")! }
    /// Every version's release notes.
    static let changelogURL = URL(string: "https://github.com/Kjell6/Tara-Browser/releases")!
    static let feedbackURL = URL(string: "https://github.com/Kjell6/Tara-Browser/issues")!
    /// Direct App Store deep link to the "Write a Review" page.
    static let writeReviewURL = URL(string: "https://apps.apple.com/app/id6804470330?action=write-review")!
}

/// Entry point: the spaces browser, signed in or not. Signed out it shows the
/// same screen with the account's content as a placeholder and a sign-in card.
struct HomeView: View {
    @State private var model = SessionModel()
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.colorScheme) private var scheme
    /// The onboarding: up from the first frame while it is due, so the home
    /// screen never flashes before it.
    @State private var showsOnboarding: Bool
    /// The page it starts on: a welcome, or the news for an earlier reader.
    @State private var onboardingOpening: OnboardingOpening
    /// The onboarding was opened again from Settings › About: the same screens
    /// as the first launch, and finishing must not touch the stored flags.
    @State private var isReplayingOnboarding = false
    /// The saved settings the onboarding started from; it writes back only
    /// what the reader changed.
    @State private var onboardingStart: OnboardingChoices
    /// The launch is held back until the first onboarding is done; a replay
    /// from Settings holds nothing back.
    @State private var launchWaitsForOnboarding: Bool

    init() {
        let pending = OnboardingStore().pending
        if pending != nil { OnboardingStore.noteShownAtLaunch() }
        _showsOnboarding = State(initialValue: pending != nil)
        _onboardingOpening = State(initialValue: pending ?? .welcome)
        _launchWaitsForOnboarding = State(initialValue: pending != nil)
        _onboardingStart = State(initialValue: Self.savedOnboardingChoices())
    }

    /// The choices as saved now. The blocker is started first, so its
    /// switches are read from disk and not its defaults.
    private static func savedOnboardingChoices() -> OnboardingChoices {
        ContentBlocker.shared.start()
        return OnboardingChoices.current(
            searchEngine: AppServices.searchEngine,
            preferences: AppServices.preferences,
            blocker: ContentBlocker.shared
        )
    }

    var body: some View {
        ZStack {
            home
                // Nothing under the onboarding takes a tap or the keyboard.
                .allowsHitTesting(!showsOnboarding)
                .accessibilityHidden(showsOnboarding)
            if showsOnboarding {
                OnboardingView(
                    opening: onboardingOpening,
                    choices: onboardingStart,
                    customEngines: AppServices.searchEngine.custom,
                    isSignedIn: model.account != nil,
                    onSignIn: { model.presentSignIn() },
                    onSignInHelp: { model.presentSignInHelp() }
                ) { choices in
                    choices.save(
                        over: onboardingStart,
                        searchEngine: AppServices.searchEngine,
                        preferences: AppServices.preferences,
                        blocker: ContentBlocker.shared
                    )
                    if !isReplayingOnboarding {
                        OnboardingStore().markCompleted()
                        // It told what is new already.
                        WhatsNewStore().markPresented()
                    }
                    isReplayingOnboarding = false
                    withAnimation(.easeOut(duration: 0.3)) { showsOnboarding = false }
                }
                .transition(.opacity)
                .zIndex(1)
            }
        }
    }

    private var home: some View {
        SpacesBrowserView(
            account: model.account,
            sessionNotice: model.sessionNotice,
            incomingLink: model.pendingOpenURL,
            onConsumeIncomingLink: { model.consumePendingOpenURL($0) },
            incomingWidgetLink: model.pendingWidgetLink,
            onConsumeWidgetLink: { model.consumePendingWidgetLink() },
            onPresentSignIn: { model.presentSignIn() },
            onPresentSignInHelp: { model.presentSignInHelp() },
            onDemoTap: { model.registerDemoTap() },
            isCovered: showsOnboarding,
            onReplayOnboarding: {
                onboardingStart = Self.savedOnboardingChoices()
                onboardingOpening = .welcome
                isReplayingOnboarding = true
                withAnimation(.easeIn(duration: 0.25)) { showsOnboarding = true }
            },
            takeLaunchAfterOnboarding: {
                defer { launchWaitsForOnboarding = false }
                return launchWaitsForOnboarding
            }
        )
        // One screen per session. Signing in or out builds the home anew, the
        // same way a launch does, instead of switching the old one in place:
        // in place, the signed-out screen could stay on display after a
        // sign-in until the next launch, although the session was stored and
        // the spaces were already loading underneath. The open pages and the
        // history live outside this screen and stay.
        .id(model.account?.uid)
        .onAppear {
            model.load()
            if let link = WidgetLinkInbox.take() { model.pendingWidgetLink = link }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { model.reloadIfSignedOut() }
            // The app may be ended while away: the browser's session cookies
            // go to their backup now, so the reader's sign-ins come back.
            if phase == .background { BrowserSessionCookies.checkpointOnBackground() }
        }
        // A link that opens Tara Browser: a web link from another app, or the
        // app's own tara:// (or older zsync://) link from a Shortcut. It opens
        // in the in-app browser at once, signed in or out.
        .onOpenURL { url in
            model.openLinkFromAnotherApp(url)
        }
        // Another browser has its data ready (Settings › Bookmarks › Import).
        .onContinueUserActivity(BrowserImportTransfer.activityType) { activity in
            BrowserImportTransfer.receive(activity)
        }
        // The Search control in Control Center (an App Intent run in this app).
        .onReceive(NotificationCenter.default.publisher(for: WidgetLinkInbox.arrived)) { _ in
            if let link = WidgetLinkInbox.take() { model.arrived(link) }
        }
        .onReceive(NotificationCenter.default.publisher(for: .zenCompanionSignedOut)) { _ in
            model.signedOut()
        }
        .onReceive(NotificationCenter.default.publisher(for: .zenCompanionSessionInvalidated)) { _ in
            model.sessionExpired()
        }
        .sheet(isPresented: $model.showMozilla, onDismiss: {
            // However the sheet closed: if a session got stored, show it now.
            model.reloadIfSignedOut()
        }) {
            MozillaSignInView { snap in
                model.completeSignIn(snap)
            }
            .presentationBackground(Palette.sheet(scheme))
        }
        .sheet(isPresented: $model.showSignInHelp) {
            SignInHelpSheet()
        }
    }
}

private struct SignInHelpSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    helpBlock(bodyKey: "signin.help.why")
                    helpBlock(titleKey: "signin.help.how_title", bodyKey: "signin.help.how")
                    helpBlock(titleKey: "signin.help.hide_title", bodyKey: "signin.help.hide")
                    Button {
                        if let url = URL(string: "https://accounts.firefox.com") {
                            ExternalBrowser.open(url)
                        }
                    } label: {
                        Text("signin.help.open_mozilla")
                            .zenFont(16, weight: .medium, design: .rounded)
                    }
                    .buttonStyle(PressedButtonStyle())
                    .padding(.top, 4)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(24)
            }
            .background(Palette.groupedBackground(scheme).ignoresSafeArea())
            .navigationTitle(Text("signin.help.title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    ToolbarIconButton(systemName: "xmark", accessibilityKey: "common.done") {
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }

    private func helpBlock(titleKey: LocalizedStringKey? = nil, bodyKey: LocalizedStringKey) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            if let titleKey {
                Text(titleKey)
                    .zenFont(15, weight: .semibold, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
            }
            Text(bodyKey)
                .zenFont(15, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.8))
                .lineSpacing(3)
        }
    }
}
