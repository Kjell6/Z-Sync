import SwiftUI
import Translation

// MARK: - Settings sheet

/// The settings screen. Zen Sync sits above one group of browser controls;
/// the browsing, feedback and about groups follow. Each group's rows either
/// change in place or open a subpage, so the browser's many options stay one
/// tap away without crowding the main screen.
struct SettingsSheet: View {
    let account: AccountSnapshot?
    let loadError: String?
    var normalTabsCapability: NormalTabsCapability = .absent
    /// The synced spaces, for the Essentials page's Zen preview and its
    /// container choice.
    var snapshot: ZenSnapshot = .empty
    /// Called right after the user picks the essentials-per-row count, so the
    /// start-page grid re-renders immediately instead of on dismissal.
    var onEssentialsColumnsChange: (EssentialsColumns) -> Void = { _ in }
    /// Starts the Mozilla sign-in from the signed-out account row.
    var onSignIn: () -> Void = {}
    /// The About row asked for the onboarding. The caller brings it up once
    /// this sheet is gone; it leaves every stored setting and flag alone.
    var onReplayOnboarding: () -> Void = {}
    /// The sign-out was confirmed. The caller gets the sign-out itself and
    /// runs it once this sheet is gone: signing out rebuilds the home screen
    /// that presents this sheet, and rebuilding it mid-dismissal froze a real
    /// iPhone on a bare background that took no touches. Without a caller it
    /// runs at once.
    var onSignOutConfirmed: (@escaping @MainActor () -> Void) -> Void = { $0() }

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Read here, not handed in: a sheet is its own presentation and must wear
    /// the appearance it is shown in, like the archive and downloads sheets.
    /// A value captured when the sheet was built could stay behind the system
    /// appearance, leaving a light sheet under a dark navigation bar.
    @Environment(\.colorScheme) private var scheme
    @State private var model = SettingsModel()
    @State private var isShowingSignOutConfirm: Bool = false
    @State private var isDefaultBrowser = DefaultBrowser().isKnownDefault()
    /// The reader went to the system's Default Apps page from here.
    @State private var choosingDefaultBrowser = false
    @Environment(\.scenePhase) private var scenePhase

    private var access: SettingsAccess {
        SettingsAccess(isSignedIn: account != nil)
    }

    private var appVersionString: String {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return String(format: String(localized: "settings.footer.version"), version, build)
    }

    /// The picker never shows a choice the capability forbids: a stored
    /// `.normal` reads as `.pinned` until normal tabs are supported again.
    private var displayedSaveKind: SaveKind {
        normalTabsCapability == .enabled ? model.saveKind : .pinned
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    defaultBrowserRow
                    zenSyncRow
                    controlsCard
                    savedSection
                    browsingSection
                    if SupporterStore.isAvailable {
                        supportRow
                    }
                    feedbackSection
                    aboutSection
                    footer
                }
                .padding(.horizontal, 20)
                .padding(.top, 16)
                .padding(.bottom, 28)
            }
            .background(Palette.groupedBackground(scheme).ignoresSafeArea())
            .navigationTitle(Text("Settings"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    ToolbarIconButton(systemName: "xmark", accessibilityKey: "common.done") {
                        dismiss()
                    }
                }
            }
        }
        .onAppear { isDefaultBrowser = DefaultBrowser().current() }
        .onChange(of: scenePhase) { _, phase in
            guard phase == .active, choosingDefaultBrowser else { return }
            choosingDefaultBrowser = false
            isDefaultBrowser = DefaultBrowser().refresh()
        }
    }

    // MARK: Account

    /// Email and demo caption on a lift card.
    private func accountBadge(_ account: AccountSnapshot) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "person.crop.circle")
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme).opacity(0.6))

            VStack(alignment: .leading, spacing: 2) {
                Text(account.isDemo ? String(localized: "demo.account_name") : account.email)
                    .zenFont(16, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
                    .lineLimit(2)
                    .minimumScaleFactor(0.8)
                if account.isDemo {
                    Text("demo.account_caption")
                        .zenFont(12, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                }
            }

            Spacer(minLength: 0)
        }
        // Same inset as every list row, so the demo caption does not sit
        // tighter than a single-line row's text.
        .listRowFrame()
        .groupedCard(scheme)
    }

    /// Signed out the account card is one row that starts the existing Mozilla
    /// sign-in flow, where the email and sign-out would be.
    private var signInCard: some View {
        Button {
            // The settings sheet has to be gone before the sign-in sheet can
            // come up: one sheet at a time from the same screen.
            dismiss()
            Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(300))
                onSignIn()
            }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: "person.crop.circle")
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))

                Text("home.sign_in")
                    .zenFont(16, weight: .medium, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme))
                    .multilineTextAlignment(.leading)

                Spacer(minLength: 8)

                SettingsChevron(scheme: scheme)
            }
            .listRowFrame()
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .groupedCard(scheme)
    }

    /// The destructive action, square on its own card.
    private func signOutButton(_ account: AccountSnapshot) -> some View {
        Button(role: .destructive) {
            isShowingSignOutConfirm = true
        } label: {
            Image(systemName: "rectangle.portrait.and.arrow.right")
                .font(.system(size: 16.5, weight: .semibold))
                .foregroundStyle(Color.red)
                .offset(x: 2.5) // balances the asymmetric glyph
                .frame(width: 54)
                // As tall as the account card beside it, however many lines
                // the card shows.
                .frame(minHeight: ListRowMetrics.minHeight, maxHeight: .infinity)
                // Same flat squircle as the account card beside it; only the red tint
                // sets it apart.
                .groupedCard(scheme, fill: Color.red.opacity(scheme == .dark ? 0.15 : 0.08))
        }
        .buttonStyle(PressedButtonStyle())
        .accessibilityLabel(Text(account.isDemo ? "demo.exit" : "home.sign_out"))
    }

    /// Email on the left, the destructive action as a compact card beside it.
    /// Signed out both make way for the sign-in row.
    private var accountCard: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let account {
                // Accessibility sizes give the badge the full width and move
                // sign-out below it; every other size keeps them side by side.
                if dynamicTypeSize.isAccessibilitySize {
                    VStack(alignment: .leading, spacing: 10) {
                        accountBadge(account)
                        signOutButton(account)
                    }
                } else {
                    HStack(spacing: 10) {
                        accountBadge(account)
                        signOutButton(account)
                    }
                    .fixedSize(horizontal: false, vertical: true)
                }
            } else {
                signInCard
            }
            if let loadError {
                HStack(alignment: .top, spacing: 8) {
                    Image(systemName: "exclamationmark.circle.fill")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(.orange)
                        .padding(.top, 1)

                    Text(loadError)
                        .zenFont(13, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.75))
                        .lineSpacing(2)
                }
                .padding(12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(
                    Color.orange.opacity(scheme == .dark ? 0.12 : 0.08),
                    in: RoundedRectangle(cornerRadius: 14, style: .continuous)
                )
            }
        }
    }

    // MARK: Default browser

    /// Opens the page in the Settings app where the default browser is picked.
    /// Gone once Tara Browser is known to be the default, as on Android.
    @ViewBuilder
    private var defaultBrowserRow: some View {
        if !isDefaultBrowser, let url = ExternalBrowser.defaultBrowserSettingsURL {
            Button {
                DefaultBrowser().willChoose()
                choosingDefaultBrowser = true
                UIApplication.shared.open(url)
            } label: {
                SettingsRow(
                    title: "settings.default_browser",
                    systemImage: "globe",
                    scheme: scheme,
                    subtitle: "settings.default_browser.subtitle \(AppBrand.name)"
                ) {
                    SettingsExternalMark(scheme: scheme)
                }
            }
            .buttonStyle(PressedButtonStyle())
            .groupedCard(scheme)
        }
    }

    // MARK: Zen Sync

    /// The account, its disclaimer and everything that syncs through it, one
    /// tap away from the root.
    private var zenSyncRow: some View {
        NavigationLink {
            zenSyncPage
        } label: {
            SettingsRow(
                title: "settings.zen_sync",
                systemImage: "person.crop.circle",
                scheme: scheme,
                subtitle: "settings.zen_sync.subtitle"
            ) {
                SettingsChevron(scheme: scheme)
            }
        }
        .buttonStyle(PressedButtonStyle())
        .groupedCard(scheme)
    }

    /// The not-affiliated note as a card of its own under the account, so it
    /// reads as part of the page rather than as fine print.
    private var disclaimerCard: some View {
        HStack(alignment: .firstTextBaseline, spacing: ListRowMetrics.iconSpacing) {
            Image(systemName: "info.circle")
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                .frame(width: ListRowMetrics.iconWidth, alignment: .center)

            // One line on purpose: a touch smaller and heavier than body text,
            // and it shrinks a little rather than wrap.
            Text("affiliation.disclaimer \(AppBrand.name)")
                .zenFont(14, weight: .medium, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.75))
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, ListRowMetrics.horizontalInset)
        .padding(.vertical, 16)
        .groupedCard(scheme)
        .accessibilityElement(children: .combine)
    }

    /// Signed out the page shows the existing sign-in entry where the account
    /// card sits; the synced rows stay away, so the account is the only thing
    /// to act on.
    private var zenSyncPage: some View {
        SettingsSubpage(title: "settings.zen_sync", scheme: scheme) {
            VStack(alignment: .leading, spacing: 8) {
                accountCard
                disclaimerCard
            }

            if access.showsSaveKind, normalTabsCapability != .absent {
                SettingsSection(title: "settings.sync", scheme: scheme) {
                    VStack(alignment: .leading, spacing: 8) {
                        saveKindRow
                            .groupedCard(scheme)

                        if normalTabsCapability == .disabled {
                            Text("settings.save_kind.normal_disabled_caption")
                                .zenFont(12, design: .rounded)
                                .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                                .padding(.horizontal, 4)
                        }
                    }
                }
            }

            if access.isSignedIn {
                SettingsSection(title: "settings.from_zen", scheme: scheme) {
                    VStack(spacing: 0) {
                        SettingsToggleRow(
                            title: "bookmarks.zen_title",
                            systemImage: "bookmark",
                            scheme: scheme,
                            subtitle: "settings.from_zen.bookmarks_subtitle",
                            isOn: $model.bookmarksZenEnabled
                        )

                        SettingsHairline(scheme: scheme)

                        NavigationLink {
                            EssentialsSettingsPage(
                                snapshot: snapshot,
                                isSignedIn: access.isSignedIn,
                                scheme: scheme
                            )
                        } label: {
                            SettingsRow(
                                title: "essentials.title",
                                systemImage: "square.grid.3x2",
                                scheme: scheme
                            ) {
                                SettingsChevron(scheme: scheme)
                            }
                        }
                        .buttonStyle(PressedButtonStyle())
                    }
                    .groupedCard(scheme)
                }

                SettingsSection(title: "settings.spaces", scheme: scheme) {
                    VStack(spacing: 0) {
                        SettingsToggleRow(
                            title: "settings.spaces_full_screen",
                            systemImage: "rectangle.portrait.on.rectangle.portrait",
                            scheme: scheme,
                            isOn: $model.spacesFullScreen
                        )

                        SettingsHairline(scheme: scheme)

                        SettingsToggleRow(
                            title: "settings.peek_space_tabs",
                            systemImage: "rectangle.portrait.on.rectangle.portrait",
                            scheme: scheme,
                            subtitle: "settings.peek_space_tabs.subtitle",
                            isOn: $model.peekSpaceTabs
                        )

                        if access.showsEssentialsColumns {
                            SettingsHairline(scheme: scheme)

                            essentialsColumnsRow
                        }

                        SettingsHairline(scheme: scheme)

                        SettingsToggleRow(
                            title: "settings.open_space_links",
                            systemImage: "safari",
                            scheme: scheme,
                            subtitle: "settings.open_space_links.subtitle",
                            isOn: $model.openSpaceLinksExternally
                        )
                    }
                    .groupedCard(scheme)
                }
            }
        }
        // On this page, not on the root behind it: the destructive card lives
        // here, and a dialog raised from the root would show behind this page.
        // An alert, not a confirmation dialog: the system compact popover a
        // dialog collapsed to repeated the button's own label and drew no
        // Cancel, so this is a title, one destructive action and Cancel.
        .alert(
            LocalizedStringKey(account?.isDemo == true ? "demo.exit.title" : "settings.sign_out.title"),
            isPresented: $isShowingSignOutConfirm
        ) {
            Button(LocalizedStringKey(account?.isDemo == true ? "demo.exit" : "home.sign_out"), role: .destructive) {
                let model = model
                onSignOutConfirmed { model.signOut() }
                dismiss()
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            Text(LocalizedStringKey(account?.isDemo == true ? "demo.exit.message" : "settings.sign_out.message"))
        }
    }

    private var saveKindRow: some View {
        SettingsRow(title: "settings.save_kind", systemImage: "pin", scheme: scheme) {
            Menu {
                ForEach(SaveKind.allCases) { kind in
                    Button {
                        model.saveKind = kind
                    } label: {
                        if displayedSaveKind == kind {
                            Label(kind.title, systemImage: "checkmark")
                        } else {
                            Text(kind.title)
                        }
                    }
                    .disabled(kind == .normal && normalTabsCapability != .enabled)
                }
            } label: {
                SettingsMenuValue(text: displayedSaveKind.title, scheme: scheme)
            }
        }
    }

    /// Signed out there are no spaces to open into: that option goes, and a
    /// stored choice reads as the tab switcher. The stored value stays, so
    /// signing back in brings the spaces back.
    private var displayedLaunchDestination: LaunchDestination {
        if !access.showsLaunchDestinationSpaces, model.launchDestination == .spaces {
            return .tabs
        }
        return model.launchDestination
    }

    private var launchDestinations: [LaunchDestination] {
        LaunchDestination.allCases.filter { access.showsLaunchDestinationSpaces || $0 != .spaces }
    }

    private var launchDestinationRow: some View {
        SettingsRow(title: "settings.launch_destination", systemImage: "arrow.up.forward.app", scheme: scheme) {
            Menu {
                ForEach(launchDestinations) { destination in
                    Button {
                        model.launchDestination = destination
                    } label: {
                        if displayedLaunchDestination == destination {
                            Label(destination.title, systemImage: "checkmark")
                        } else {
                            Text(destination.title)
                        }
                    }
                }
            } label: {
                SettingsMenuValue(text: displayedLaunchDestination.title, scheme: scheme)
            }
        }
    }

    // MARK: Controls

    /// The one group under Zen Sync: how the browser is laid out, what it
    /// opens to, and the Tabs page with its layout and archive choices.
    private var controlsCard: some View {
        VStack(spacing: 0) {
            VStack(alignment: .leading, spacing: 2) {
                SettingsTitleRow(title: "settings.controls", scheme: scheme)

                ControlsModePicker(mode: $model.browserControlsMode, scheme: scheme)
                    .padding(.horizontal, 16)
            }
            .padding(.bottom, 12)

            SettingsHairline(scheme: scheme)

            launchDestinationRow

            SettingsHairline(scheme: scheme)

            NavigationLink {
                TabsSettingsPage(model: model, scheme: scheme)
            } label: {
                SettingsRow(
                    title: "settings.tabs",
                    systemImage: "rectangle.on.rectangle",
                    scheme: scheme
                ) {
                    SettingsChevron(scheme: scheme)
                }
            }
            .buttonStyle(PressedButtonStyle())
        }
        .groupedCard(scheme)
    }

    private var essentialsColumnsRow: some View {
        SettingsRow(title: "settings.essentials_columns", systemImage: "rectangle.grid.3x2", scheme: scheme) {
            Menu {
                ForEach(EssentialsColumns.allCases) { columns in
                    Button {
                        model.essentialsColumns = columns
                        onEssentialsColumnsChange(columns)
                    } label: {
                        if model.essentialsColumns == columns {
                            Label(columns.title, systemImage: "checkmark")
                        } else {
                            Text(columns.title)
                        }
                    }
                }
            } label: {
                SettingsMenuValue(text: model.essentialsColumns.title, scheme: scheme)
            }
        }
    }

    // MARK: Saved

    /// What the browser keeps for later: the essentials above the search and
    /// the bookmarks pages. Each row opens its own page.
    private var savedSection: some View {
        SettingsSection(title: "settings.saved", scheme: scheme) {
            VStack(spacing: 0) {
                NavigationLink {
                    EssentialsSettingsPage(
                        snapshot: snapshot,
                        isSignedIn: access.isSignedIn,
                        scheme: scheme
                    )
                } label: {
                    SettingsRow(
                        title: "essentials.title",
                        systemImage: "square.grid.3x2",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())

                SettingsHairline(scheme: scheme)

                NavigationLink {
                    BookmarksSettingsPage(model: model, isSignedIn: access.isSignedIn, scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "bookmarks.title",
                        systemImage: "bookmark",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())
            }
            .groupedCard(scheme)
        }
    }

    // MARK: Browsing

    /// Three rows, each opening its own page. No values on the right: the
    /// choices are made on the page, not previewed here.
    private var browsingSection: some View {
        SettingsSection(title: "settings.browsing", scheme: scheme) {
            VStack(spacing: 0) {
                NavigationLink {
                    PrivacySettingsPage(model: model, scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "settings.privacy_blocking",
                        systemImage: "shield.lefthalf.filled",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())

                SettingsHairline(scheme: scheme)

                NavigationLink {
                    SearchSettingsPage(model: model, scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "settings.search_engine",
                        systemImage: "magnifyingglass",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())


                SettingsHairline(scheme: scheme)

                NavigationLink {
                    GlobalSiteSettingsPage(model: model, scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "settings.global_site_settings",
                        systemImage: "globe",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())
            }
            .groupedCard(scheme)
        }
    }

    // MARK: Feedback

    private var feedbackSection: some View {
        SettingsSection(title: "settings.feedback", scheme: scheme) {
            VStack(spacing: 0) {
                Link(destination: Legal.feedbackURL) {
                    SettingsRow(title: "legal.feedback", systemImage: "bubble.left.and.text.bubble.right", scheme: scheme) {
                        SettingsExternalMark(scheme: scheme)
                    }
                }

                SettingsHairline(scheme: scheme)

                Link(destination: Legal.writeReviewURL) {
                    SettingsRow(title: "legal.write_review", systemImage: "star", scheme: scheme) {
                        EmptyView()
                    }
                }
                .buttonStyle(PressedButtonStyle())
            }
            .groupedCard(scheme)
        }
    }

    // MARK: Support

    /// One row on the main page; tips and the supporter app icons live on
    /// their own subpage. iOS 18 and later only (`SupporterStore.isAvailable`).
    private var supportRow: some View {
        SettingsSection(title: "Support", scheme: scheme) {
            supportLink
        }
    }

    private var supportLink: some View {
        NavigationLink {
            SupporterPage(scheme: scheme)
        } label: {
            SettingsRow(
                title: "Support \(AppBrand.name)",
                systemImage: "heart",
                scheme: scheme,
                subtitle: "Tips and supporter app icons"
            ) {
                SettingsChevron(scheme: scheme)
            }
        }
        .buttonStyle(PressedButtonStyle())
        .groupedCard(scheme)
    }

    // MARK: About

    private var aboutSection: some View {
        SettingsSection(title: "settings.about", scheme: scheme) {
            VStack(spacing: 0) {
                // The release notes of every version, on GitHub.
                Link(destination: Legal.changelogURL) {
                    SettingsRow(title: "settings.whats_new", systemImage: "sparkles", scheme: scheme) {
                        SettingsExternalMark(scheme: scheme)
                    }
                }

                SettingsHairline(scheme: scheme)

                // The onboarding again, exactly as the first launch showed it.
                // The sheet goes first, so it is not up behind a sheet still
                // sliding away; the parent brings it up on dismissal.
                Button {
                    onReplayOnboarding()
                    dismiss()
                } label: {
                    SettingsRow(title: "settings.onboarding", systemImage: "map", scheme: scheme) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())

                SettingsHairline(scheme: scheme)

                Link(destination: Legal.publicPolicyURL) {
                    SettingsRow(title: "legal.privacy", systemImage: "hand.raised", scheme: scheme) {
                        SettingsExternalMark(scheme: scheme)
                    }
                }

                SettingsHairline(scheme: scheme)

                NavigationLink {
                    LicensesSettingsPage(scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "settings.licenses",
                        systemImage: "doc.text",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())
            }
            .groupedCard(scheme)
        }
    }

    // MARK: Footer

    /// The version and the author, small and centred under the last group.
    /// The open-source attributions live on the Licenses page.
    private var footer: some View {
        VStack(spacing: 1) {
            Text(appVersionString)
            Text("settings.footer.credit")
        }
        .zenFont(12, design: .rounded)
        .foregroundStyle(Palette.ink(scheme).opacity(0.4))
        .multilineTextAlignment(.center)
        .frame(maxWidth: .infinity)
        .padding(.top, 2)
    }
}

// MARK: - Browser subpages

/// The shared frame of a Browser subpage: a scrolling column of cards on the
/// grouped background, titled in the navigation bar.
private struct SettingsSubpage<Content: View>: View {
    let title: LocalizedStringKey
    let scheme: ColorScheme
    @ViewBuilder var content: Content

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                content
            }
            .padding(.horizontal, 20)
            .padding(.top, 16)
            .padding(.bottom, 32)
        }
        .background(Palette.groupedBackground(scheme).ignoresSafeArea())
        .navigationTitle(Text(title))
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// Search Engine: the engine list with the custom engines in it, and adding a
/// new one.
private struct SearchSettingsPage: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    var body: some View {
        SettingsSubpage(title: "settings.search_engine", scheme: scheme) {
            VStack(spacing: 0) {
                ForEach(model.availableSearchEngines) { engine in
                    engineRow(engine)
                    SettingsHairline(scheme: scheme)
                }

                NavigationLink {
                    AddSearchEngineView(model: model, scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "settings.search_engine.add",
                        systemImage: "plus",
                        scheme: scheme,
                        color: Palette.accent(scheme)
                    ) {
                        EmptyView()
                    }
                }
                .buttonStyle(PressedButtonStyle())
            }
            .groupedCard(scheme)
        }
    }

    /// Tapping the row picks the engine. Custom engines carry a delete button.
    private func engineRow(_ engine: SearchEngine) -> some View {
        let isSelected = model.selectedSearchEngine.id == engine.id
        let isCustom = model.customSearchEngines.contains { $0.id == engine.id }
        return HStack(spacing: 12) {
            Button {
                model.selectedSearchEngine = engine
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: "checkmark")
                        .font(.system(size: 14, weight: .bold))
                        .foregroundStyle(Palette.accent(scheme))
                        .frame(width: 20)
                        .opacity(isSelected ? 1 : 0)
                    Text(engine.displayName)
                        .zenFont(16, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                    Spacer(minLength: 8)
                }
                .padding(.vertical, ListRowMetrics.verticalInset)
                .frame(minHeight: ListRowMetrics.minHeight)
                .contentShape(Rectangle())
            }
            .buttonStyle(PressedButtonStyle())
            .accessibilityAddTraits(isSelected ? .isSelected : [])

            if isCustom {
                Button(role: .destructive) {
                    model.deleteCustomSearchEngine(engine)
                } label: {
                    Image(systemName: "trash")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(Color.red.opacity(0.8))
                        .frame(width: 44, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(LiquidPressButtonStyle())
                .accessibilityLabel(Text("Delete"))
            }
        }
        .padding(.leading, ListRowMetrics.horizontalInset)
        .padding(.trailing, isCustom ? 6 : ListRowMetrics.horizontalInset)
    }
}

/// Essentials: the tiles above the address field while a search starts.
/// Whether they show, a preview (or, for the custom set, the editor), and
/// where they come from.
private struct EssentialsSettingsPage: View {
    let snapshot: ZenSnapshot
    let isSignedIn: Bool
    let scheme: ColorScheme

    @Bindable private var store = SearchEssentialsStore.shared
    @State private var isAdding = false
    @State private var newAddress = ""
    @State private var newName = ""
    /// Why the last address could not be added: already there, or no address.
    @State private var refusedAsDuplicate: Bool?
    @State private var renaming: SearchEssential?
    @State private var renameDraft = ""

    private var source: SearchEssentialsSource { store.source(signedIn: isSignedIn) }
    private var containers: [ZenEssentialsContainer] { SearchEssentialsStore.containers(in: snapshot) }

    var body: some View {
        SettingsSubpage(title: "essentials.title", scheme: scheme) {
            VStack(alignment: .leading, spacing: 8) {
                SettingsToggleRow(
                    title: "essentials.show_in_search",
                    systemImage: "magnifyingglass",
                    scheme: scheme,
                    isOn: $store.isEnabled
                )
                .groupedCard(scheme)

                footnote("essentials.show_in_search.footer")
            }

            if store.isEnabled {
                SettingsSection(title: source == .custom ? "essentials.edit" : "essentials.preview", scheme: scheme) {
                    preview
                }

                SettingsSection(title: "essentials.source", scheme: scheme) {
                    VStack(alignment: .leading, spacing: 8) {
                        sourceCard
                        // Only while the essentials come from Zen.
                        if isSignedIn && source == .zen {
                            footnote("affiliation.disclaimer \(AppBrand.name)")
                        }
                    }
                }
            }
        }
        .animation(.easeOut(duration: 0.2), value: store.isEnabled)
        .animation(.easeOut(duration: 0.2), value: source)
        .alert(String(localized: "essentials.add_title"), isPresented: $isAdding) {
            TextField(String(localized: "essentials.address_placeholder"), text: $newAddress)
                .keyboardType(.URL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            TextField(String(localized: "essentials.name_placeholder"), text: $newName)
            Button("common.cancel", role: .cancel) {}
            Button("essentials.add_confirm") {
                if !store.addCustom(typed: newAddress, title: newName) {
                    refusedAsDuplicate = store.containsCustom(typed: newAddress)
                }
            }
        }
        .alert(
            String(localized: refusedAsDuplicate == true ? "essentials.duplicate" : "essentials.invalid_address"),
            isPresented: Binding(get: { refusedAsDuplicate != nil }, set: { if !$0 { refusedAsDuplicate = nil } })
        ) {
            Button("common.ok", role: .cancel) {}
        } message: {
            Text(refusedAsDuplicate == true ? "essentials.duplicate.message" : "essentials.invalid_address.message")
        }
        .alert(
            String(localized: "essentials.rename_title"),
            isPresented: Binding(get: { renaming != nil }, set: { if !$0 { renaming = nil } })
        ) {
            TextField(String(localized: "tabs.rename_placeholder"), text: $renameDraft)
            Button("common.cancel", role: .cancel) {}
            Button("tabs.rename") {
                if let id = renaming?.customID {
                    store.renameCustom(id: id, title: renameDraft)
                }
            }
        }
    }

    // MARK: Preview

    /// The search layer itself, as it opens on a new page: the same glass,
    /// field and tiles in the real proportions, scaled to the card. The
    /// custom set adds the "+" tile and its edit menu.
    private var preview: some View {
        let tiles = store.previewTiles(source: source, snapshot: snapshot)
        return Group {
            if source == .zen, tiles.isEmpty {
                Text("essentials.zen_empty")
                    .zenFont(13, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 22)
                    .padding(.horizontal, 12)
            } else {
                SearchLayerPreview {
                    SearchEssentialsGrid(
                        essentials: tiles,
                        showsAddTile: source == .custom && store.custom.count < SearchEssentialsStore.customLimit,
                        onAdd: beginAdding,
                        onRemove: source == .custom ? { essential in
                            if let id = essential.customID { store.removeCustom(id: id) }
                        } : nil,
                        onRename: source == .custom ? { essential in
                            renameDraft = essential.title
                            renaming = essential
                        } : nil,
                        onMove: source == .custom ? { essential, offset in
                            if let id = essential.customID { store.moveCustom(id: id, by: offset) }
                        } : nil
                    )
                }
                .padding(.top, 18)
            }
        }
        .frame(maxWidth: .infinity)
        .groupedCard(scheme)
        .clipShape(RoundedRectangle(cornerRadius: Palette.groupedCornerRadius, style: .continuous))
    }

    private func beginAdding() {
        newAddress = ""
        newName = ""
        isAdding = true
    }

    // MARK: Source

    private var sourceCard: some View {
        VStack(spacing: 0) {
            sourceRow(.custom, title: LocalizedStringKey(AppBrand.name), systemImage: "square.grid.2x2")

            SettingsHairline(scheme: scheme)

            sourceRow(.zen, title: "essentials.source.zen", systemImage: "arrow.triangle.2.circlepath")
                .disabled(!isSignedIn)
                .opacity(isSignedIn ? 1 : 0.45)

            if source == .zen, !containers.isEmpty {
                SettingsHairline(scheme: scheme)
                containerRow
            }
        }
        .groupedCard(scheme)
    }

    private func sourceRow(_ value: SearchEssentialsSource, title: LocalizedStringKey, systemImage: String) -> some View {
        let isSelected = source == value
        return Button {
            store.setSource(value)
        } label: {
            SettingsRow(title: title, systemImage: systemImage, scheme: scheme) {
                Image(systemName: "checkmark")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(Palette.accent(scheme))
                    .opacity(isSelected ? 1 : 0)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(PressedButtonStyle())
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    /// Only while Zen keeps its essentials per container: which container's
    /// set the row shows. Zen syncs no container names, so each one is named
    /// after the spaces that use it.
    private var containerRow: some View {
        let selected = store.resolvedContainer(in: snapshot)
        let title = containers.first { $0.key == selected }?.title ?? ""
        return SettingsRow(title: "essentials.container", systemImage: "square.stack", scheme: scheme) {
            Menu {
                ForEach(containers) { container in
                    Button {
                        store.zenContainer = container.key
                    } label: {
                        if container.key == selected {
                            Label(container.title, systemImage: "checkmark")
                        } else {
                            Text(container.title)
                        }
                    }
                }
            } label: {
                SettingsMenuValue(text: title, scheme: scheme)
            }
        }
    }

    private func footnote(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .zenFont(12, design: .rounded)
            .foregroundStyle(Palette.ink(scheme).opacity(0.45))
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 4)
    }
}

/// Tabs: how open tabs are arranged in the switcher, and how long they stay
/// before they are closed.
private struct TabsSettingsPage: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    var body: some View {
        SettingsSubpage(title: "settings.tabs", scheme: scheme) {
            SettingsSection(title: "settings.layout", scheme: scheme) {
                VStack(spacing: 0) {
                    SettingsTitleRow(title: "settings.tab_layout", scheme: scheme)

                    TabLayoutPicker(layout: $model.tabLayout, scheme: scheme)
                        .padding(.horizontal, 16)
                        .padding(.bottom, 12)
                }
                .groupedCard(scheme)
            }

            SettingsSection(title: "settings.archive", scheme: scheme) {
                KeptPageLifetimeCard(lifetime: $model.keptPageLifetime, scheme: scheme)
            }

            SettingsSection(title: "settings.private_tabs", scheme: scheme) {
                PrivateTabLockRows(scheme: scheme)
                    .groupedCard(scheme)
            }
        }
    }
}

/// "Archive inactive tabs" with its menu, in its card: Settings → Tabs and the
/// top of the archive show this one view, so both look and read the same.
struct KeptPageLifetimeCard: View {
    @Binding var lifetime: KeptPageLifetime
    let scheme: ColorScheme

    var body: some View {
        // The whole row opens the menu, as on Android, not only its value.
        Menu {
            ForEach(KeptPageLifetime.allCases) { option in
                Button {
                    lifetime = option
                } label: {
                    if lifetime == option {
                        Label(option.title, systemImage: "checkmark")
                    } else {
                        Text(option.title)
                    }
                }
            }
        } label: {
            SettingsRow(title: "settings.archive_after", systemImage: "clock", scheme: scheme) {
                SettingsMenuValue(text: lifetime.shortTitle, scheme: scheme)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .groupedCard(scheme)
    }
}

/// "Lock with Face ID". Off until turned on here: only that tap lets the
/// system ask whether Tara Browser may use Face ID, and the switch moves once the
/// check has passed. Turning it off asks again.
private struct PrivateTabLockRows: View {
    let scheme: ColorScheme
    @State private var lock = PrivateTabLock.shared

    var body: some View {
        VStack(spacing: 0) {
            PrivateTabLockRow(scheme: scheme)
            // Only with the lock on: whether Face ID comes up by itself.
            if lock.isEnabled {
                SettingsHairline(scheme: scheme)
                SettingsToggleRow(
                    title: "settings.unlock_private_tabs_manually",
                    systemImage: "hand.tap",
                    scheme: scheme,
                    subtitle: "settings.unlock_private_tabs_manually.subtitle \(lock.methodName)",
                    isOn: Binding(
                        get: { lock.unlocksManually },
                        set: { lock.setUnlocksManually($0) }
                    )
                )
            }
        }
    }
}

private struct PrivateTabLockRow: View {
    let scheme: ColorScheme
    @State private var lock = PrivateTabLock.shared
    /// The switch as shown, ahead of the check while it runs.
    @State private var pending: Bool?

    var body: some View {
        let method = lock.methodName
        // Without a passcode it cannot be turned on; turned on before the
        // passcode was removed, it can still be turned off.
        let canCheck = lock.isAvailable
        let available = canCheck || lock.isEnabled
        SettingsToggleRow(
            title: "settings.lock_private_tabs \(method)",
            systemImage: "lock",
            scheme: scheme,
            subtitle: canCheck
                ? "settings.lock_private_tabs.subtitle \(method)"
                : "settings.lock_private_tabs.unavailable",
            isOn: Binding(
                get: { pending ?? lock.isEnabled },
                set: { on in
                    guard pending == nil else { return }
                    pending = on
                    Task {
                        await lock.setEnabled(on)
                        pending = nil
                    }
                }
            )
        )
        .disabled(!available)
    }
}

/// Global Site Settings: how every site is displayed, translated and opened,
/// and clearing what websites stored.
private struct GlobalSiteSettingsPage: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    @State private var isShowingClearWebsiteData = false

    var body: some View {
        SettingsSubpage(title: "settings.global_site_settings", scheme: scheme) {
            SettingsSection(title: "settings.display", scheme: scheme) {
                VStack(spacing: 0) {
                    SettingsToggleRow(
                        title: "settings.force_dark_mode",
                        systemImage: "moon.stars",
                        scheme: scheme,
                        subtitle: "settings.force_dark_mode.subtitle",
                        isOn: $model.forceDark
                    )

                    if model.forceDark {
                        SettingsHairline(scheme: scheme)

                        SettingsRow(title: "settings.when", systemImage: "clock", scheme: scheme) {
                            Menu {
                                ForEach(ForceDarkSchedule.allCases) { schedule in
                                    Button {
                                        model.forceDarkSchedule = schedule
                                    } label: {
                                        if model.forceDarkSchedule == schedule {
                                            Label(schedule.title, systemImage: "checkmark")
                                        } else {
                                            Text(schedule.title)
                                        }
                                    }
                                }
                            } label: {
                                SettingsMenuValue(text: model.forceDarkSchedule.title, scheme: scheme)
                            }
                        }
                    }

                    SettingsHairline(scheme: scheme)

                    SettingsToggleRow(
                        title: "settings.request_desktop",
                        systemImage: "desktopcomputer",
                        scheme: scheme,
                        subtitle: "settings.request_desktop.subtitle",
                        isOn: $model.requestDesktopSite
                    )

                    SettingsHairline(scheme: scheme)

                    SettingsRow(title: "settings.page_zoom", systemImage: "plus.magnifyingglass", scheme: scheme) {
                        Menu {
                            ForEach(SettingsModel.pageZoomLevels, id: \.self) { level in
                                Button {
                                    model.pageZoom = level
                                } label: {
                                    if model.pageZoom == level {
                                        Label(zoomTitle(level), systemImage: "checkmark")
                                    } else {
                                        Text(zoomTitle(level))
                                    }
                                }
                            }
                        } label: {
                            SettingsMenuValue(text: zoomTitle(model.pageZoom), scheme: scheme)
                        }
                    }
                }
                .groupedCard(scheme)
            }

            // Nothing to choose where the engine cannot run: on iOS 17 the
            // section is absent, as the browser's translate row is.
            if PageTranslator.isAvailable {
                SettingsSection(title: "settings.translation", scheme: scheme) {
                    TranslationSettingsBlock(model: model, scheme: scheme)
                }
            }

            SettingsSection(title: "settings.links", scheme: scheme) {
                VStack(spacing: 0) {
                    SettingsToggleRow(
                        title: "settings.link_previews",
                        systemImage: "eye",
                        scheme: scheme,
                        subtitle: "settings.link_previews.subtitle",
                        isOn: $model.linkPreviews
                    )
                }
                .groupedCard(scheme)
            }

            SettingsSection(title: "settings.website_data", scheme: scheme) {
                VStack(spacing: 0) {
                    Button {
                        isShowingClearWebsiteData = true
                    } label: {
                        SettingsRow(
                            title: "settings.clear_website_data",
                            systemImage: "trash",
                            scheme: scheme,
                            color: .red
                        ) {
                            EmptyView()
                        }
                    }
                    .buttonStyle(PressedButtonStyle())
                }
                .groupedCard(scheme)
            }
        }
        .confirmationDialog(
            "settings.clear_website_data",
            isPresented: $isShowingClearWebsiteData,
            titleVisibility: .visible
        ) {
            Button("settings.clear_website_data", role: .destructive) {
                BrowserWebsiteData.clearAll()
            }
            Button("common.cancel", role: .cancel) {}
        } message: {
            Text("settings.clear_website_data.message")
        }
    }

    private func zoomTitle(_ level: Int) -> String {
        String(format: String(localized: "settings.page_zoom.value"), level)
    }
}

/// Translation: the language pages go into, and whether they are translated
/// as they load. Both are the reader's own choices on this phone. The block
/// sits inside Global Site Settings' Translation section.
private struct TranslationSettingsBlock: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    /// The engine's languages, in English name order; empty until they load.
    @State private var languages: [TranslationLanguageOption] = []

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(spacing: 0) {
                SettingsRow(title: "settings.translation.target", systemImage: "character.bubble", scheme: scheme) {
                    Menu {
                        Button {
                            model.translationTargetLanguage = ""
                        } label: {
                            if model.translationTargetLanguage.isEmpty {
                                Label { Text(phoneLanguageLabel) } icon: { Image(systemName: "checkmark") }
                            } else {
                                Text(phoneLanguageLabel)
                            }
                        }
                        ForEach(languages) { language in
                            Button {
                                model.translationTargetLanguage = language.code
                            } label: {
                                if chosenTarget == language.code {
                                    Label { Text(language.name) } icon: { Image(systemName: "checkmark") }
                                } else {
                                    Text(language.name)
                                }
                            }
                        }
                    } label: {
                        SettingsMenuValue(text: targetName, scheme: scheme)
                    }
                }

                SettingsHairline(scheme: scheme)

                SettingsToggleRow(
                    title: "settings.translation.auto",
                    systemImage: "text.page",
                    scheme: scheme,
                    isOn: $model.translatePagesAutomatically
                )
            }
            .groupedCard(scheme)

            Text("settings.translation.footer")
                .zenFont(12, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 4)
        }
        .task { await loadLanguages() }
    }

    /// "Phone language (German)": the default, and the language a new install
    /// translates into.
    private var phoneLanguageLabel: String {
        String(
            format: String(localized: "settings.translation.phone_language"),
            PageLanguage.displayName(for: PageTranslationTarget.device.languageCode)
        )
    }

    /// What the picker shows: the chosen language, or the phone's own.
    private var targetName: String {
        guard let chosen = chosenTarget else {
            return PageLanguage.displayName(for: PageTranslationTarget.device.languageCode)
        }
        return languages.first { $0.code.caseInsensitiveCompare(chosen) == .orderedSame }?.name
            ?? PageLanguage.displayName(for: chosen)
    }

    /// The stored choice, spelled the way the picker lists it: a stored plain
    /// "zh" is Simplified Chinese, which is what Apple translates it as.
    private var chosenTarget: String? {
        let stored = model.translationTargetLanguage.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !stored.isEmpty else { return nil }
        return PageTranslationTarget(languageCode: stored).languageCode
    }

    /// Apple's list of languages, once per visit. One entry per language and
    /// script: Traditional and Simplified Chinese are two targets, not one.
    private func loadLanguages() async {
        guard #available(iOS 18.0, *) else { return }
        let supported = await LanguageAvailability().supportedLanguages
        var seen = Set<String>()
        var options: [TranslationLanguageOption] = []
        for language in supported {
            guard let identifier = Self.identifier(of: language),
                  let code = PageLanguage.translationTarget(of: identifier),
                  seen.insert(code.lowercased()).inserted else { continue }
            options.append(TranslationLanguageOption(code: code, name: Self.englishName(of: code)))
        }
        options.sort { $0.name.localizedStandardCompare($1.name) == .orderedAscending }
        languages = options
    }

    /// The language and the script Apple lists it with, when that is a script
    /// the language is not always written in: `Locale.Language.script` also
    /// names the only script a language has ("Latn" for German), which no
    /// reader picks.
    private static func identifier(of language: Locale.Language) -> String? {
        guard let code = language.languageCode?.identifier.lowercased(), !code.isEmpty else { return nil }
        let usual = Locale.Language(identifier: code).script?.identifier
        guard let script = language.script?.identifier, script != usual else { return code }
        let lowercased = script.lowercased()
        return "\(code)-\(lowercased.prefix(1).uppercased() + lowercased.dropFirst())"
    }

    /// English names, so the list reads the same whatever the phone's language.
    private static func englishName(of identifier: String) -> String {
        let locale = Locale(identifier: "en")
        if let name = locale.localizedString(forIdentifier: identifier) { return name }
        let code = PageLanguage.baseCode(of: identifier) ?? identifier
        return locale.localizedString(forLanguageCode: code) ?? code
    }
}

/// One language the engine can translate into.
private struct TranslationLanguageOption: Identifiable, Equatable {
    let code: String
    /// The name in English.
    let name: String

    var id: String { code }
}

/// Privacy & Blocking: HTTPS-only mode and the blocking switches for every site. Clearing what
/// websites stored lives on Global Site Settings.
private struct PrivacySettingsPage: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    var body: some View {
        SettingsSubpage(title: "settings.privacy_blocking", scheme: scheme) {
            SettingsSection(title: "settings.blocking", scheme: scheme) {
                ContentBlockingSettingsView(scheme: scheme) {
                    SettingsSubpage(title: "blocking.regional", scheme: scheme) {
                        RegionalFiltersList(scheme: scheme)
                    }
                }
            }

            SettingsSection(title: "settings.connection", scheme: scheme) {
                SettingsToggleRow(
                    title: "settings.https_only",
                    systemImage: "lock",
                    scheme: scheme,
                    subtitle: "settings.https_only.subtitle",
                    isOn: $model.httpsOnly
                )
                .groupedCard(scheme)
            }
        }
    }
}

// MARK: - Licenses

/// The open-source components the app ships with, one card each. The rows open
/// the licence or project page in the browser, like every other legal link.
private struct LicensesSettingsPage: View {
    let scheme: ColorScheme

    var body: some View {
        SettingsSubpage(title: "settings.licenses", scheme: scheme) {
            Text("licenses.intro")
                .zenFont(13, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.55))
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 4)

            SettingsSection(title: "licenses.zen_icons", scheme: scheme) {
                licencesCard(
                    title: "licenses.mpl",
                    subtitle: "licenses.zen_icons.detail",
                    systemImage: "square.stack.3d.up",
                    url: "https://www.mozilla.org/MPL/2.0/"
                )
            }

            SettingsSection(title: "licenses.filter_lists", scheme: scheme) {
                licencesCard(
                    title: "licenses.cc_by_sa",
                    subtitle: "licenses.filter_lists.detail",
                    systemImage: "shield.lefthalf.filled",
                    url: "https://easylist.to/pages/licence.html"
                )
            }

            SettingsSection(title: "licenses.autoconsent", scheme: scheme) {
                licencesCard(
                    title: "licenses.mpl",
                    subtitle: "licenses.autoconsent.detail",
                    systemImage: "checkmark.seal",
                    url: "https://github.com/duckduckgo/autoconsent"
                )
            }
        }
    }

    private func licencesCard(
        title: LocalizedStringKey,
        subtitle: LocalizedStringKey,
        systemImage: String,
        url: String
    ) -> some View {
        VStack(spacing: 0) {
            if let destination = URL(string: url) {
                Link(destination: destination) {
                    SettingsRow(title: title, systemImage: systemImage, scheme: scheme, subtitle: subtitle) {
                        SettingsExternalMark(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())
            }
        }
        .groupedCard(scheme)
    }
}

// MARK: - Row building blocks

/// Uppercase label above a card.
private struct SettingsSection<Content: View>: View {
    let title: LocalizedStringKey
    let scheme: ColorScheme
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .zenFont(13.5, weight: .semibold, design: .rounded)
                .tracking(0)
                .foregroundStyle(Palette.ink(scheme).opacity(0.62))
                .padding(.horizontal, 4)

            content
        }
    }
}

private struct SettingsHairline: View {
    let scheme: ColorScheme

    var body: some View {
        Rectangle()
            .fill(Palette.separator(scheme))
            .frame(height: 0.5)
            .padding(.leading, ListRowMetrics.hairlineLeading)
    }
}

/// The settings flavour of `ListRow`: the app's ink, a muted subtitle.
private struct SettingsRow<Trailing: View>: View {
    let title: LocalizedStringKey
    let systemImage: String
    let scheme: ColorScheme
    var subtitle: LocalizedStringKey? = nil
    var color: Color? = nil
    @ViewBuilder var trailing: () -> Trailing

    var body: some View {
        ListRow(
            title: Text(title),
            systemImage: systemImage,
            subtitle: subtitle.map { Text($0) },
            tint: color ?? Palette.ink(scheme),
            secondary: Palette.ink(scheme).opacity(0.5),
            trailing: trailing
        )
    }
}

/// The same row shape, but the whole row toggles and the switch sits right.
// MARK: - Bookmarks page

/// The two bookmark sources, each with its own switch. Every source that is
/// on gets its own page before the first space and a place in the save menus.
private struct BookmarksSettingsPage: View {
    @Bindable var model: SettingsModel
    let isSignedIn: Bool
    let scheme: ColorScheme

    var body: some View {
        SettingsSubpage(title: "bookmarks.title", scheme: scheme) {
            VStack(alignment: .leading, spacing: 8) {
                VStack(spacing: 0) {
                    SettingsToggleRow(
                        title: "bookmarks.app_title \(AppBrand.name)",
                        systemImage: "bookmark",
                        scheme: scheme,
                        subtitle: "bookmarks.custom_subtitle",
                        isOn: $model.bookmarksCustomEnabled
                    )

                    SettingsHairline(scheme: scheme)

                    SettingsToggleRow(
                        title: "bookmarks.zen_title",
                        systemImage: "arrow.triangle.2.circlepath",
                        scheme: scheme,
                        subtitle: "bookmarks.zen_subtitle",
                        isOn: Binding(
                            get: { isSignedIn && model.bookmarksZenEnabled },
                            set: { model.bookmarksZenEnabled = $0 }
                        )
                    )
                    .disabled(!isSignedIn)
                    .opacity(isSignedIn ? 1 : 0.5)

                    // Only while Zen's bookmarks are actually in use.
                    if isSignedIn && model.bookmarksZenEnabled {
                        SettingsHairline(scheme: scheme)

                        SettingsToggleRow(
                            title: "bookmarks.zen_toolbar_only_title",
                            systemImage: "menubar.rectangle",
                            scheme: scheme,
                            subtitle: "bookmarks.zen_toolbar_only_subtitle",
                            isOn: $model.bookmarksZenToolbarOnly
                        )
                    }
                }
                .groupedCard(scheme)

                // Only while Zen's bookmarks are actually in use.
                if isSignedIn && model.bookmarksZenEnabled {
                    note("affiliation.disclaimer \(AppBrand.name)")
                }
            }

            // Last on the page: most people need it once, if ever.
            if BrowserImportTransfer.isAvailable {
                Button { BrowserImportTransfer.start() } label: {
                    SettingsRow(
                        title: "import.title",
                        systemImage: "square.and.arrow.down",
                        scheme: scheme,
                        subtitle: "import.subtitle"
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())
                .groupedCard(scheme)
            }
        }
        // An import switches the app's own bookmarks on under this page.
        .onReceive(NotificationCenter.default.publisher(for: .bookmarksDidChange)) { _ in
            model.reloadCustomBookmarksSwitch()
        }
    }

    private func note(_ key: LocalizedStringKey) -> some View {
        Text(key)
            .zenFont(12, design: .rounded)
            .foregroundStyle(Palette.ink(scheme).opacity(0.45))
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, 4)
    }
}

private struct SettingsToggleRow: View {
    let title: LocalizedStringKey
    let systemImage: String
    let scheme: ColorScheme
    var subtitle: LocalizedStringKey? = nil
    @Binding var isOn: Bool

    var body: some View {
        ListToggleRow(
            title: Text(title),
            systemImage: systemImage,
            subtitle: subtitle.map { Text($0) },
            tint: Palette.ink(scheme),
            secondary: Palette.ink(scheme).opacity(0.5),
            isOn: $isOn
        )
    }
}

private struct SettingsChevron: View {
    let scheme: ColorScheme

    var body: some View {
        Image(systemName: "chevron.right")
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(Palette.ink(scheme).opacity(0.3))
    }
}

private struct SettingsExternalMark: View {
    let scheme: ColorScheme

    var body: some View {
        Image(systemName: "arrow.up.right")
            .font(.system(size: 12, weight: .semibold))
            .foregroundStyle(Palette.ink(scheme).opacity(0.3))
    }
}

private struct SettingsMenuValue: View {
    let text: String
    let scheme: ColorScheme

    var body: some View {
        HStack(spacing: 4) {
            Text(text)
                .zenFont(15.5, design: .rounded)
            Image(systemName: "chevron.up.chevron.down")
                .font(.system(size: 10, weight: .semibold))
        }
        .foregroundStyle(Palette.ink(scheme).opacity(0.65))
    }
}

/// A row-style title inside a card: the same font and indent as a row label,
/// with no icon, value or chevron. Used for Controls and Tab layout.
private struct SettingsTitleRow: View {
    let title: LocalizedStringKey
    let scheme: ColorScheme

    var body: some View {
        HStack(spacing: 12) {
            Color.clear
                .frame(width: 20, height: 1)
            Text(title)
                .zenFont(16, weight: .medium, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.top, 11)
        .padding(.bottom, 4)
        .frame(minHeight: 44, alignment: .leading)
    }
}

/// Filled accent with a check when the option is picked, an outlined dot
/// otherwise.
private struct SettingsSelectionDot: View {
    let isSelected: Bool
    let scheme: ColorScheme

    var body: some View {
        ZStack {
            Circle()
                .fill(isSelected ? Palette.accent(scheme) : Color.clear)
            Circle()
                .strokeBorder(
                    isSelected ? Palette.accent(scheme) : Palette.ink(scheme).opacity(0.3),
                    lineWidth: 1.4
                )
            if isSelected {
                Image(systemName: "checkmark")
                    .font(.system(size: 9, weight: .bold))
                    .foregroundStyle(Palette.cell(scheme))
            }
        }
        .frame(width: 16, height: 16)
    }
}

/// Two phone silhouettes, the picked controls mode checked below.
private struct ControlsModePicker: View {
    @Binding var mode: BrowserControlsMode
    let scheme: ColorScheme

    var body: some View {
        HStack(spacing: 10) {
            ForEach(BrowserControlsMode.allCases) { option in
                Button {
                    mode = option
                } label: {
                    VStack(spacing: 7) {
                        PhoneControlsPreview(
                            isMinimal: option == .minimal,
                            isSelected: mode == option,
                            scheme: scheme
                        )
                        Text(option.title)
                            .zenFont(12, weight: .semibold, design: .rounded)
                            .foregroundStyle(Palette.ink(scheme))
                        SettingsSelectionDot(isSelected: mode == option, scheme: scheme)
                    }
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityAddTraits(mode == option ? .isSelected : [])
            }
        }
        .padding(.top, 6)
    }
}

/// A phone outline with the real bar's shapes: the address capsule over the
/// dock (circle, capsule, circle), or only the dock. Nothing at the top.
private struct PhoneControlsPreview: View {
    let isMinimal: Bool
    let isSelected: Bool
    let scheme: ColorScheme

    var body: some View {
        let tint = isSelected ? Palette.accent(scheme) : Palette.ink(scheme).opacity(0.6)
        ZStack(alignment: .bottom) {
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .strokeBorder(tint, lineWidth: 1.4)

            VStack(spacing: 3) {
                if !isMinimal {
                    Capsule()
                        .fill(tint)
                        .frame(height: 8)
                }
                HStack(spacing: 0) {
                    Circle().fill(tint).frame(width: 8, height: 8)
                    Spacer(minLength: 0)
                    Capsule().fill(tint).frame(width: 14, height: 8)
                    Spacer(minLength: 0)
                    Circle().fill(tint).frame(width: 8, height: 8)
                }
                .padding(.horizontal, 1)
            }
            .padding(.horizontal, 5)
            .padding(.bottom, 6)
        }
        .frame(width: 46, height: 72)
        .accessibilityHidden(true)
    }
}

/// App switcher and grid, drawn in the same selection style as Controls.
private struct TabLayoutPicker: View {
    @Binding var layout: TabLayout
    let scheme: ColorScheme

    var body: some View {
        HStack(spacing: 10) {
            ForEach(TabLayout.allCases) { option in
                Button {
                    layout = option
                } label: {
                    VStack(spacing: 7) {
                        TabLayoutPreview(
                            layout: option,
                            isSelected: layout == option,
                            scheme: scheme
                        )
                        Text(option.title)
                            .zenFont(12, weight: .semibold, design: .rounded)
                            .foregroundStyle(Palette.ink(scheme))
                        SettingsSelectionDot(isSelected: layout == option, scheme: scheme)
                    }
                    .frame(maxWidth: .infinity)
                    .contentShape(Rectangle())
                }
                .buttonStyle(PressedButtonStyle())
                .accessibilityAddTraits(layout == option ? .isSelected : [])
            }
        }
        .padding(.top, 6)
    }
}

/// A phone outline, like the Controls previews: the app switcher's cards
/// tucked behind the front one, or the grid's three rows of two tiles.
private struct TabLayoutPreview: View {
    let layout: TabLayout
    let isSelected: Bool
    let scheme: ColorScheme

    var body: some View {
        let tint = isSelected ? Palette.accent(scheme) : Palette.ink(scheme).opacity(0.6)
        ZStack {
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .strokeBorder(tint, lineWidth: 1.4)

            switch layout {
            case .appSwitcher:
                ZStack {
                    card(tint.opacity(0.3), width: 20, height: 36)
                        .scaleEffect(0.82)
                        .offset(x: -10)
                    card(tint.opacity(0.55), width: 20, height: 36)
                        .scaleEffect(0.91)
                        .offset(x: -4)
                    card(tint, width: 20, height: 36)
                        .offset(x: 4)
                }
            case .grid:
                VStack(spacing: 3) {
                    ForEach(0..<3, id: \.self) { _ in
                        HStack(spacing: 4) {
                            card(tint, width: 15, height: 15)
                            card(tint, width: 15, height: 15)
                        }
                    }
                }
            }
        }
        .frame(width: 46, height: 72)
        .accessibilityHidden(true)
    }

    private func card(_ fill: Color, width: CGFloat, height: CGFloat) -> some View {
        RoundedRectangle(cornerRadius: 3, style: .continuous)
            .fill(fill)
            .frame(width: width, height: height)
    }
}

// MARK: - Add custom search engine

/// Own page for adding a user-defined engine. A custom engine is just a URL
/// template with a `{query}` placeholder; the "paste a search link" shortcut
/// derives that template from a real search URL. On success the new engine is
/// selected and this page pops back to the settings screen.
private struct AddSearchEngineView: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    @Environment(\.dismiss) private var dismiss
    @State private var draftName = ""
    @State private var draftTemplate = ""
    @State private var pastedURL = ""
    @State private var validationError: SearchEngineValidation?
    @State private var didAttemptAdd = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                pasteCard
                orSeparator
                manualCard

                if didAttemptAdd, let validationError {
                    Text(message(for: validationError))
                        .zenFont(13, design: .rounded)
                        .foregroundStyle(.orange)
                        .padding(.horizontal, 4)
                }

                addButton
            }
            .padding(.horizontal, 20)
            .padding(.top, 16)
            .padding(.bottom, 32)
        }
        .background(Palette.groupedBackground(scheme).ignoresSafeArea())
        .navigationTitle(Text("Add Search Engine"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private var pasteCard: some View {
        VStack(spacing: 0) {
            field(
                title: "Paste a search link",
                text: $pastedURL,
                placeholder: "https://example.com/?q=hello",
                hint: "Search once in the engine you want, copy the address, paste it here.",
                isURL: true
            )
        }
        .groupedCard(scheme)
        .onChange(of: pastedURL) { _, newValue in
            guard let derived = SearchEngineTemplate.derive(fromPastedURL: newValue) else { return }
            draftTemplate = derived
            if draftName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
               let name = SearchEngineTemplate.suggestedName(fromTemplate: derived) {
                draftName = name
            }
            validationError = nil
        }
    }

    private var manualCard: some View {
        VStack(spacing: 0) {
            field(title: "Name", text: $draftName, placeholder: "My search", isURL: false)
            fieldDivider
            field(
                title: "Search URL",
                text: $draftTemplate,
                placeholder: "https://example.com/search?q={query}",
                hint: "Replace the search term with {query}.",
                isURL: true
            )
        }
        .groupedCard(scheme)
    }

    private var addButton: some View {
        Button {
            didAttemptAdd = true
            if let error = model.addCustomSearchEngine(name: draftName, template: draftTemplate) {
                validationError = error
            } else {
                dismiss()
            }
        } label: {
            Text("Add Search Engine")
                .zenFont(15.5, weight: .semibold, design: .rounded)
                .foregroundStyle(Palette.onAccent(scheme))
                .frame(maxWidth: .infinity)
                .frame(minHeight: 48)
                .modifier(DomedFill(shape: RoundedRectangle(cornerRadius: 14, style: .continuous), scheme: scheme, fill: Palette.accent(scheme)))
        }
        .buttonStyle(LiquidPressButtonStyle())
    }

    private var fieldDivider: some View {
        Rectangle()
            .fill(Palette.separator(scheme))
            .frame(height: 0.5)
            .padding(.horizontal, 16)
    }

    /// "or enter it manually" — makes it explicit that the shortcut above and
    /// the fields below are two ways to do the same thing, not two steps.
    private var orSeparator: some View {
        HStack(spacing: 10) {
            dividerLine
            Text("or enter it manually")
                .zenFont(12, weight: .medium, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                .fixedSize(horizontal: false, vertical: true)
            dividerLine
        }
        .padding(.horizontal, 4)
    }

    private var dividerLine: some View {
        Rectangle()
            .fill(Palette.separator(scheme))
            .frame(maxWidth: .infinity)
            .frame(height: 0.5)
    }

    private func field(
        title: LocalizedStringKey,
        text: Binding<String>,
        placeholder: String,
        hint: LocalizedStringKey? = nil,
        isURL: Bool
    ) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title)
                .zenFont(12, weight: .medium, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.5))
            TextField(placeholder, text: text)
                .zenFont(15, design: .rounded)
                .foregroundStyle(Palette.ink(scheme))
                .textInputAutocapitalization(isURL ? .never : .words)
                .autocorrectionDisabled()
                .keyboardType(isURL ? .URL : .default)
            if let hint {
                Text(hint)
                    .zenFont(11, design: .rounded)
                    .foregroundStyle(Palette.ink(scheme).opacity(0.4))
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }

    private func message(for error: SearchEngineValidation) -> LocalizedStringKey {
        switch error {
        case .emptyName: return "Enter a name for the search engine."
        case .invalidURL: return "Enter a valid http:// or https:// URL."
        case .missingPlaceholder: return "Add {query} where the search term should go."
        }
    }
}
