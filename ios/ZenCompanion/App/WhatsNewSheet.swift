import SwiftUI

/// The What's New sheet: the release's notes, and for readers whose default
/// browser is another one, the onboarding's "Make Tara your default" after
/// them.
struct WhatsNewSheet: View {
    var release: WhatsNewRelease = .latest

    private enum Page { case notes, defaultBrowser }

    /// Left before the default-browser page last time: it comes alone.
    @State private var page: Page = WhatsNewStore().defaultPagePending ? .defaultBrowser : .notes
    @State private var offersDefaultBrowser = Self.forcesDefaultBrowserPage || !DefaultBrowser().isKnownDefault()
    /// The reader went to the system's Default Apps page from here.
    @State private var choosingDefaultBrowser = false
    /// They came back and the app could not see a yes.
    @State private var returnedFromSettings = false
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var scheme
    @Environment(\.verticalSizeClass) private var verticalSizeClass

    var body: some View {
        VStack(spacing: 0) {
            ZStack {
                switch page {
                case .notes:
                    notes.transition(.move(edge: .leading).combined(with: .opacity))
                case .defaultBrowser:
                    // These readers have waited for it. The longer title does without a line below.
                    OnboardingPage(title: "whats_new.default.title", subtitle: nil) {
                        DefaultBrowserDemo()
                    }
                    .transition(.move(edge: .trailing).combined(with: .opacity))
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            buttons
        }
        .padding(.top, 36)
        .frame(maxWidth: verticalSizeClass == .compact ? .infinity : SpacesLayout.maxWidth)
        .frame(maxWidth: .infinity)
        .background { OnboardingBackdrop().ignoresSafeArea() }
        .dynamicTypeSize(...DynamicTypeSize.accessibility2)
        .onAppear {
            offersDefaultBrowser = Self.forcesDefaultBrowserPage || !DefaultBrowser().current()
            notePendingDefaultPage()
        }
        .onChange(of: page) { _, _ in notePendingDefaultPage() }
        .onReturnFromDefaultBrowserSettings(away: $choosingDefaultBrowser) { isDefault in
            returnedFromSettings = true
            if isDefault { dismiss() }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: page)
        .presentationDetents([.large])
        // While the default-browser page still follows, a swipe would throw
        // it away unseen: Continue is the only way on.
        .presentationDragIndicator(holdsSecondPage ? .hidden : .visible)
        .interactiveDismissDisabled(holdsSecondPage)
    }

    /// Until its page is up, the question waits for the next start: the
    /// changelog link, or a link opening in Tara, can close the sheet first.
    private func notePendingDefaultPage() {
        WhatsNewStore().setDefaultPagePending(page == .notes && offersDefaultBrowser)
    }

    private var holdsSecondPage: Bool { page == .notes && offersDefaultBrowser }

    /// Debug builds started with `-whatsNewNotDefault` show the default-browser
    /// page even where Tara is the default already.
    private static var forcesDefaultBrowserPage: Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-whatsNewNotDefault")
        #else
        false
        #endif
    }

    // MARK: Notes

    private var notes: some View {
        let ink = Palette.ink(scheme)
        return ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                VStack(alignment: .leading, spacing: 10) {
                    Text(verbatim: release.title)
                        .zenFont(30, weight: .bold, design: .rounded)
                        .foregroundStyle(ink)
                        .accessibilityAddTraits(.isHeader)
                    Text(verbatim: release.subtitle)
                        .zenFont(16, design: .rounded)
                        .foregroundStyle(ink.opacity(0.58))
                }
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(release.shownItems) { item in
                        row(item, ink: ink)
                    }
                }
                changelogLink(ink: ink)
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 24)
            .padding(.vertical, 12)
        }
        .scrollBounceBehavior(.basedOnSize)
    }

    private func row(_ item: WhatsNewItem, ink: Color) -> some View {
        HStack(spacing: 16) {
            Image(systemName: item.symbol)
                .font(.system(size: 22, weight: .semibold))
                .foregroundStyle(ink)
                .frame(width: 34)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: item.title)
                    .zenFont(17, weight: .semibold, design: .rounded)
                    .foregroundStyle(ink)
                Text(verbatim: item.detail)
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(ink.opacity(0.62))
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 15)
        // Answers a touch like the glass buttons do, though it leads nowhere.
        .onboardingGlass(onboardingCardShape, interactive: true)
        .accessibilityElement(children: .combine)
    }

    private func changelogLink(ink: Color) -> some View {
        Link(destination: release.changelogURL) {
            HStack(spacing: 5) {
                Text("whats_new.changelog")
                Image(systemName: "arrow.up.right")
                    .font(.system(size: 11, weight: .bold))
                    .accessibilityHidden(true)
            }
            .zenFont(15, weight: .semibold, design: .rounded)
            .foregroundStyle(ink)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .frame(maxWidth: .infinity)
        .padding(.top, -12)
    }

    // MARK: Buttons

    private var buttons: some View {
        // Sideways the sheet is short: both share one row.
        let layout = verticalSizeClass == .compact
            ? AnyLayout(HStackLayout(spacing: 12))
            : AnyLayout(VStackLayout(spacing: 6))
        return layout {
            PrimaryCapsuleButton(titleKey: primaryTitle, scheme: scheme, action: primaryAction)
            if page == .defaultBrowser {
                // Where the system does not tell whether the choice was made,
                // "Not now" would be wrong after the trip.
                OnboardingSecondaryButton(title: returnedFromSettings ? "common.done" : "onboarding.default.not_now") {
                    dismiss()
                }
            }
        }
        .padding(.horizontal, 24)
        .padding(.top, 24)
        .padding(.bottom, page == .notes ? 12 : 0)
    }

    private var primaryTitle: LocalizedStringKey {
        if page == .defaultBrowser { return "onboarding.default.set" }
        return offersDefaultBrowser ? "onboarding.continue" : "common.done"
    }

    private func primaryAction() {
        if page == .defaultBrowser {
            guard let url = ExternalBrowser.defaultBrowserSettingsURL else { return dismiss() }
            DefaultBrowser().willChoose()
            choosingDefaultBrowser = true
            UIApplication.shared.open(url)
        } else if offersDefaultBrowser {
            withAnimation(.spring(response: 0.45, dampingFraction: 0.9)) { page = .defaultBrowser }
        } else {
            dismiss()
        }
    }
}
