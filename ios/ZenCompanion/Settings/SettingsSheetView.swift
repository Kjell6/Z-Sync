import SwiftUI
import Translation

// MARK: - Settings sheet

/// The settings screen. Rows are grouped and change in place, except the
/// Browser group: its three rows (Search, Pages & tabs, Privacy & blocking)
/// each lead to a subpage, so the browser's many options stay one tap away
/// without crowding the main screen. The account and the start choices (how a
/// shared link is saved, what a cold start opens) sit on their own above the
/// groups.
struct SettingsSheet: View {
    let account: AccountSnapshot?
    let loadError: String?
    var normalTabsCapability: NormalTabsCapability = .absent
    /// Called right after the user picks the essentials-per-row count, so the
    /// start-page grid re-renders immediately instead of on dismissal.
    var onEssentialsColumnsChange: (EssentialsColumns) -> Void = { _ in }
    /// Starts the Mozilla sign-in from the signed-out account row.
    var onSignIn: () -> Void = {}

    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    /// Read here, not handed in: a sheet is its own presentation and must wear
    /// the appearance it is shown in, like the archive and downloads sheets.
    /// A value captured when the sheet was built could stay behind the system
    /// appearance, leaving a light sheet under a dark navigation bar.
    @Environment(\.colorScheme) private var scheme
    @State private var model = SettingsModel()
    @State private var isShowingSignOutConfirm: Bool = false
    @State private var isShowingWhatsNew: Bool = false

    private var access: SettingsAccess {
        SettingsAccess(isSignedIn: account != nil)
    }

    private var appVersionString: String {
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0"
        let build = Bundle.main.infoDictionary?["CFBundleVersion"] as? String ?? "1"
        return "Version \(version) (\(build))"
    }

    /// The picker never shows a choice the capability forbids: a stored
    /// `.normal` reads as `.pinned` until normal tabs are supported again.
    private var displayedSaveKind: SaveKind {
        normalTabsCapability == .enabled ? model.saveKind : .pinned
    }

    var body: some View {
        @Bindable var model = model

        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    accountCard
                    startCard
                    if access.showsLaunchDestinationSpaces {
                        spacesFullScreenCard
                    }
                    browserSection
                    if access.showsEssentialsColumns {
                        layoutSection(model: model)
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
            .confirmationDialog(
                LocalizedStringKey(account?.isDemo == true ? "demo.exit" : "home.sign_out"),
                isPresented: $isShowingSignOutConfirm,
                titleVisibility: .visible
            ) {
                Button(LocalizedStringKey(account?.isDemo == true ? "demo.exit" : "home.sign_out"), role: .destructive) {
                    dismiss()
                    model.signOut()
                }
                Button("common.cancel", role: .cancel) {}
            }
            .sheet(isPresented: $isShowingWhatsNew) {
                WhatsNewSheet(release: WhatsNewRelease.latest, scheme: scheme)
                    .presentationDetents([.large])
                    .presentationDragIndicator(.visible)
            }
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
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .frame(minHeight: 54)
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
            .padding(.horizontal, 16)
            .frame(minHeight: 54)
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
                .frame(minHeight: 54, maxHeight: .infinity)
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

    // MARK: Start choices

    /// What a shared link is saved as, and what the app opens to on a cold
    /// start: two choices, each on its own card.
    private var startCard: some View {
        VStack(spacing: 20) {
            if access.showsSaveKind, normalTabsCapability != .absent {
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

            launchDestinationRow
                .groupedCard(scheme)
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

    /// The spaces full screen, on its own card under "Open app to". Signed
    /// out there are no spaces, so the row goes like that option.
    private var spacesFullScreenCard: some View {
        @Bindable var model = model
        return VStack(spacing: 0) {
            SettingsToggleRow(
                title: "settings.spaces_full_screen",
                systemImage: "rectangle.portrait.on.rectangle.portrait",
                scheme: scheme,
                isOn: $model.spacesFullScreen
            )
        }
        .groupedCard(scheme)
    }

    // MARK: Browser

    /// Three rows, each opening its own page. No values on the right: the
    /// choices are made on the page, not previewed here.
    private var browserSection: some View {
        SettingsSection(title: "Browser", scheme: scheme) {
            VStack(spacing: 0) {
                NavigationLink {
                    SearchSettingsPage(model: model, scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "settings.search",
                        systemImage: "magnifyingglass",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())

                SettingsHairline(scheme: scheme)

                NavigationLink {
                    PagesSettingsPage(model: model, scheme: scheme)
                } label: {
                    SettingsRow(
                        title: "settings.pages_tabs",
                        systemImage: "bookmark",
                        scheme: scheme
                    ) {
                        SettingsChevron(scheme: scheme)
                    }
                }
                .buttonStyle(PressedButtonStyle())

                SettingsHairline(scheme: scheme)

                NavigationLink {
                    PrivacySettingsPage(scheme: scheme)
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

                // Nothing to choose where the engine cannot run: on iOS 17 the
                // row is absent, as the browser's translate row is.
                if PageTranslator.isAvailable {
                    SettingsHairline(scheme: scheme)

                    NavigationLink {
                        TranslationSettingsPage(model: model, scheme: scheme)
                    } label: {
                        SettingsRow(
                            title: "settings.translation",
                            systemImage: "translate",
                            scheme: scheme
                        ) {
                            SettingsChevron(scheme: scheme)
                        }
                    }
                    .buttonStyle(PressedButtonStyle())
                }
            }
            .groupedCard(scheme)
        }
    }

    // MARK: Layout

    private func layoutSection(model: SettingsModel) -> some View {
        SettingsSection(title: "Layout", scheme: scheme) {
            VStack(spacing: 0) {
                if access.showsEssentialsColumns {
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
            }
            .groupedCard(scheme)
        }
    }

    // MARK: Feedback

    private var feedbackSection: some View {
        SettingsSection(title: "Feedback", scheme: scheme) {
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

    // MARK: About

    private var aboutSection: some View {
        SettingsSection(title: "About", scheme: scheme) {
            VStack(spacing: 0) {
                Button {
                    isShowingWhatsNew = true
                } label: {
                    SettingsRow(title: "settings.whats_new", systemImage: "sparkles", scheme: scheme) {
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

                SettingsRow(title: "app.name", systemImage: "info.circle", scheme: scheme) {
                    Text(appVersionString)
                        .zenFont(14, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.4))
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

    /// The legal notice. The open-source attributions that used to sit under it
    /// live on the Licenses page, the last row of Settings.
    private var footer: some View {
        Text("home.disclaimer")
            .zenFont(13, weight: .regular, design: .rounded)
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

/// Search: the engine list with the custom engines in it, and adding a new one.
private struct SearchSettingsPage: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    var body: some View {
        SettingsSubpage(title: "settings.search", scheme: scheme) {
            SettingsSection(title: "settings.search_engine", scheme: scheme) {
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
                            color: Palette.coral(scheme)
                        ) {
                            EmptyView()
                        }
                    }
                    .buttonStyle(PressedButtonStyle())
                }
                .groupedCard(scheme)
            }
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
                        .foregroundStyle(Palette.coral(scheme))
                        .frame(width: 20)
                        .opacity(isSelected ? 1 : 0)
                    Text(engine.displayName)
                        .zenFont(16, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                    Spacer(minLength: 8)
                }
                .frame(minHeight: 54)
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
        .padding(.leading, 16)
        .padding(.trailing, isCustom ? 6 : 16)
    }
}

/// Pages & tabs: which pages survive, how long kept pages live, whether they
/// are darkened, and whether tabs open in the default browser instead of the
/// built-in one.
private struct PagesSettingsPage: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    var body: some View {
        SettingsSubpage(title: "settings.pages_tabs", scheme: scheme) {
            VStack(spacing: 0) {
                SettingsToggleRow(
                    title: "settings.keep_only_chosen",
                    systemImage: "bookmark",
                    scheme: scheme,
                    subtitle: "settings.keep_only_chosen.subtitle",
                    isOn: $model.keepOnlyChosenPages
                )

                SettingsHairline(scheme: scheme)

                SettingsRow(title: "settings.kept_lifetime", systemImage: "clock", scheme: scheme) {
                    Menu {
                        ForEach(KeptPageLifetime.allCases) { lifetime in
                            Button {
                                model.keptPageLifetime = lifetime
                            } label: {
                                if model.keptPageLifetime == lifetime {
                                    Label(lifetime.title, systemImage: "checkmark")
                                } else {
                                    Text(lifetime.title)
                                }
                            }
                        }
                    } label: {
                        SettingsMenuValue(text: model.keptPageLifetime.title, scheme: scheme)
                    }
                }
            }
            .groupedCard(scheme)

            VStack(spacing: 0) {
                SettingsToggleRow(
                    title: "Force dark mode",
                    systemImage: "moon.stars",
                    scheme: scheme,
                    subtitle: "Darkens websites that have no dark mode of their own",
                    isOn: $model.forceDark
                )

                if model.forceDark {
                    SettingsHairline(scheme: scheme)

                    SettingsRow(title: "When", systemImage: "clock", scheme: scheme) {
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
            }
            .groupedCard(scheme)

            VStack(spacing: 0) {
                SettingsToggleRow(
                    title: "settings.ask_before_apps",
                    systemImage: "square.grid.2x2",
                    scheme: scheme,
                    subtitle: "settings.ask_before_apps.subtitle",
                    isOn: $model.askBeforeOpeningApps
                )

                SettingsHairline(scheme: scheme)

                SettingsToggleRow(
                    title: "settings.peek_space_tabs",
                    systemImage: "rectangle.portrait.on.rectangle.portrait",
                    scheme: scheme,
                    subtitle: "settings.peek_space_tabs.subtitle",
                    isOn: $model.peekSpaceTabs
                )

                SettingsHairline(scheme: scheme)

                SettingsToggleRow(
                    title: "settings.external_browser",
                    systemImage: "safari",
                    scheme: scheme,
                    isOn: $model.alwaysOpenExternally
                )
            }
            .groupedCard(scheme)

            VStack(spacing: 0) {
                SettingsToggleRow(
                    title: "settings.minimal_mode",
                    systemImage: "rectangle.bottomthird.inset.filled",
                    scheme: scheme,
                    subtitle: "settings.minimal_mode.subtitle",
                    isOn: $model.browserMinimalMode
                )
            }
            .groupedCard(scheme)
        }
    }
}

/// Translation: the language pages go into, and whether they are translated
/// as they load. Both are the reader's own choices on this phone.
private struct TranslationSettingsPage: View {
    @Bindable var model: SettingsModel
    let scheme: ColorScheme

    /// The engine's languages, in English name order; empty until they load.
    @State private var languages: [TranslationLanguageOption] = []

    var body: some View {
        SettingsSubpage(title: "settings.translation", scheme: scheme) {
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

/// Privacy & blocking: the three blocking switches for every site, and
/// clearing what websites stored.
private struct PrivacySettingsPage: View {
    let scheme: ColorScheme

    @State private var isShowingClearWebsiteData = false

    var body: some View {
        SettingsSubpage(title: "settings.privacy_blocking", scheme: scheme) {
            ContentBlockingSettingsView(scheme: scheme)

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
            .padding(.leading, 44)
    }
}

/// Icon, title and an optional subtitle on the left; the caller supplies what
/// goes on the right. Sized like every other row in the app.
private struct SettingsRow<Trailing: View>: View {
    let title: LocalizedStringKey
    let systemImage: String
    let scheme: ColorScheme
    var subtitle: LocalizedStringKey? = nil
    var color: Color? = nil
    @ViewBuilder var trailing: () -> Trailing

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        let tint = color ?? Palette.ink(scheme)
        // Accessibility sizes stack the label over its control; every other
        // size keeps the design's single row, wrapping the label if needed.
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 10) {
                    label(tint: tint)
                    trailing()
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }
            } else {
                HStack(spacing: 12) {
                    label(tint: tint)
                    Spacer(minLength: 8)
                    trailing()
                }
            }
        }
        .padding(.horizontal, 16)
        // Breathing room above and below, so a row grows with its text: one
        // line stays at the design height, a two-line subtitle gets taller
        // instead of squeezed.
        .padding(.vertical, 11)
        .frame(minHeight: 54)
        .contentShape(Rectangle())
    }

    private func label(tint: Color) -> some View {
        HStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.system(size: 15, weight: .semibold))
                .foregroundStyle(tint.opacity(0.6))
                .frame(width: 20, alignment: .center)

            VStack(alignment: .leading, spacing: 3) {
                Text(title)
                    .zenFont(16, weight: .medium, design: .rounded)
                    .foregroundStyle(tint)
                if let subtitle {
                    Text(subtitle)
                        .zenFont(12, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                }
            }
        }
    }
}

/// The same row shape, but the whole row toggles and the switch sits right.
private struct SettingsToggleRow: View {
    let title: LocalizedStringKey
    let systemImage: String
    let scheme: ColorScheme
    var subtitle: LocalizedStringKey? = nil
    @Binding var isOn: Bool

    var body: some View {
        Toggle(isOn: $isOn) {
            HStack(spacing: 12) {
                Image(systemName: systemImage)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                    .frame(width: 20, alignment: .center)

                VStack(alignment: .leading, spacing: 3) {
                    Text(title)
                        .zenFont(16, weight: .medium, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                    if let subtitle {
                        Text(subtitle)
                            .zenFont(12, design: .rounded)
                            .foregroundStyle(Palette.ink(scheme).opacity(0.5))
                    }
                }
            }
        }
        .tint(Palette.coral(scheme))
        .padding(.horizontal, 16)
        // Breathing room above and below, so a row grows with its text: one
        // line stays at the design height, a two-line subtitle gets taller
        // instead of squeezed.
        .padding(.vertical, 11)
        .frame(minHeight: 54)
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
                .foregroundStyle(.white)
                .frame(maxWidth: .infinity)
                .frame(minHeight: 48)
                .modifier(DomedFill(shape: RoundedRectangle(cornerRadius: 14, style: .continuous), scheme: scheme, fill: Palette.coral(scheme)))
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
