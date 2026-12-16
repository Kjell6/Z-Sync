import SwiftUI

private extension BlockCategory {
    var symbol: String {
        switch self {
        case .ads: return "hand.raised"
        case .trackers: return "eye.slash"
        case .cookieBanners: return "checkmark.seal"
        }
    }

    var title: LocalizedStringKey {
        switch self {
        case .ads: return "blocking.ads"
        case .trackers: return "blocking.trackers"
        case .cookieBanners: return "blocking.cookie_banners"
        }
    }
}

private extension CookieBannerMode {
    var title: LocalizedStringKey {
        switch self {
        case .decline: return "blocking.cookie_mode.decline"
        case .accept: return "blocking.cookie_mode.accept"
        case .off: return "blocking.cookie_mode.off"
        }
    }

    var detail: LocalizedStringKey {
        switch self {
        case .decline: return "blocking.cookie_mode.decline_detail"
        case .accept: return "blocking.cookie_mode.accept_detail"
        case .off: return "blocking.cookie_mode.off_detail"
        }
    }
}

/// The three switches, in the card style of the settings sheet.
private struct BlockingSwitches: View {
    let scheme: ColorScheme
    let isOn: (BlockCategory) -> Bool
    let onChange: (BlockCategory, Bool) -> Void
    var isEnabled: (BlockCategory) -> Bool = { _ in true }
    /// The three-way banner choice replaces its switch in Settings; Site
    /// Settings keeps a switch, which is its off list.
    var showsCookieModePicker = false
    var cookieMode = CookieBannerMode.decline
    var onCookieModeChange: (CookieBannerMode) -> Void = { _ in }
    /// The "Hide ad spaces" switch, shown under the three in Settings only.
    var showsCosmetic = false
    var cosmeticOn = true
    var cosmeticEnabled = true
    var onCosmeticChange: (Bool) -> Void = { _ in }
    /// A last row under the switches, in the same card: Settings puts the
    /// link to the regional filters there.
    var footerRow: AnyView? = nil
    /// Row ink. Inside the browser menu the rows sit on the panel's glass and
    /// follow the menu's own `Color.primary`; every other surface uses the
    /// app's own ink.
    var ink: Color? = nil
    /// A grouped list passes `Palette.cell`; the menu leaves it nil and keeps
    /// the glass lift.
    var fill: Color? = nil

    private var rowInk: Color { ink ?? Palette.ink(scheme) }

    /// The hairline between rows: the menu's own ink on its glass, the app's
    /// separator colour on a cell.
    private var rowHairline: Color {
        ink == nil ? Palette.separator(scheme) : rowInk.opacity(0.15)
    }

    var body: some View {
        let rows = VStack(spacing: 0) {
            ForEach(Array(BlockCategory.allCases.enumerated()), id: \.element) { index, category in
                if index > 0 {
                    divider
                }
                if category == .cookieBanners, showsCookieModePicker {
                    cookieModeRow
                } else {
                    row(category)
                }
            }
            if showsCosmetic {
                divider
                cosmeticRow
            }
            if let footerRow {
                divider
                footerRow
            }
        }
        // A grouped page gets the borderless card; the browser menu keeps the
        // glass lift its rows sit on.
        if let fill {
            rows.groupedCard(scheme, fill: fill)
        } else {
            rows.liftCard(scheme)
        }
    }

    private var divider: some View {
        Rectangle()
            .fill(rowHairline)
            .frame(height: 0.5)
            .padding(.leading, ListRowMetrics.hairlineLeading)
    }

    /// The subtitle's colour on either surface.
    private var rowSecondary: Color { rowInk.opacity(0.5) }

    private func row(_ category: BlockCategory) -> some View {
        let enabled = isEnabled(category)
        return ListToggleRow(
            title: Text(category.title),
            systemImage: category.symbol,
            subtitle: enabled ? nil : Text("blocking.off_in_settings"),
            tint: rowInk,
            secondary: rowSecondary,
            isOn: Binding(get: { isOn(category) }, set: { onChange(category, $0) })
        )
        .disabled(!enabled)
    }

    /// The native menu picker the old cookie banner switch became. Its row
    /// names the choice on the right and explains what that choice does.
    private var cookieModeRow: some View {
        ListRow(
            title: Text("blocking.cookie_banners"),
            systemImage: "checkmark.seal",
            subtitle: Text(cookieMode.detail),
            tint: rowInk,
            secondary: rowSecondary
        ) {
            // The menu style only draws its own label in a Form, so the row
            // carries the name and the picker shows just the choice.
            Picker(selection: Binding(get: { cookieMode }, set: onCookieModeChange)) {
                ForEach(CookieBannerMode.allCases) { mode in
                    Text(mode.title).tag(mode)
                }
            } label: {
                Text("blocking.cookie_banners")
            }
            .pickerStyle(.menu)
            .labelsHidden()
            .tint(rowInk)
            .foregroundStyle(rowInk)
            .fixedSize()
        }
    }

    private var cosmeticRow: some View {
        ListToggleRow(
            title: Text("blocking.cosmetic"),
            systemImage: "rectangle.slash",
            subtitle: Text(cosmeticEnabled ? "blocking.cosmetic_detail" : "blocking.off_in_settings"),
            tint: rowInk,
            secondary: rowSecondary,
            isOn: Binding(get: { cosmeticOn }, set: onCosmeticChange)
        )
        .disabled(!cosmeticEnabled)
    }
}

/// The body of the "Content blocking" settings page: the switches for every
/// site and what feeds them. The page title names it, so no header here.
/// `regionalFilters` is the page the "Regional filters" row opens; the
/// settings sheet owns the page frame.
struct ContentBlockingSettingsView<RegionalPage: View>: View {
    let scheme: ColorScheme
    @ViewBuilder var regionalFilters: () -> RegionalPage
    private var blocker: ContentBlocker { .shared }

    var body: some View {
        BlockingSwitches(
            scheme: scheme,
            isOn: { blocker.settings.isOn($0) },
            onChange: { category, on in blocker.update(blocker.settings.with(category, on: on)) },
            showsCookieModePicker: true,
            cookieMode: blocker.settings.cookieBannerMode,
            onCookieModeChange: { blocker.update(blocker.settings.withCookieBannerMode($0)) },
            showsCosmetic: true,
            cosmeticOn: blocker.settings.cosmetic,
            cosmeticEnabled: blocker.settings.ads,
            onCosmeticChange: { blocker.update(blocker.settings.withCosmetic(on: $0)) },
            footerRow: AnyView(regionalRow),
            fill: Palette.cell(scheme)
        )
    }

    /// Only a chevron on the right: what is on shows on the page itself.
    private var regionalRow: some View {
        NavigationLink {
            regionalFilters()
        } label: {
            ListRow(
                title: Text("blocking.regional"),
                systemImage: "globe",
                subtitle: blocker.settings.ads ? nil : Text("blocking.off_in_settings"),
                tint: Palette.ink(scheme),
                secondary: Palette.ink(scheme).opacity(0.5)
            ) {
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(Palette.ink(scheme).opacity(0.3))
            }
        }
        .buttonStyle(PressedButtonStyle())
        .disabled(!blocker.settings.ads)
    }
}

/// The switches of the "Regional filters" page: one per language, in a card,
/// with the line that says what they do. Off while ad blocking is off.
struct RegionalFiltersList: View {
    let scheme: ColorScheme
    private var blocker: ContentBlocker { .shared }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(spacing: 0) {
                ForEach(Array(FilterList.regional.enumerated()), id: \.element.id) { index, list in
                    if index > 0 {
                        Rectangle()
                            .fill(Palette.separator(scheme))
                            .frame(height: 0.5)
                            .padding(.leading, ListRowMetrics.hairlineLeading)
                    }
                    ListToggleRow(
                        title: Text(verbatim: list.title ?? list.id),
                        systemImage: "globe",
                        tint: Palette.ink(scheme),
                        secondary: Palette.ink(scheme).opacity(0.5),
                        isOn: Binding(
                            get: { blocker.settings.enabledRegionalLists.contains(list.id) },
                            set: { blocker.update(blocker.settings.withRegionalList(list.id, on: $0)) }
                        )
                    )
                    .disabled(!blocker.settings.ads)
                }
            }
            .groupedCard(scheme, fill: Palette.cell(scheme))

            Text("blocking.regional.footer")
                .zenFont(12, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.45))
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 4)
        }
    }
}

/// "Site Settings" inside the browser menu: everything on this page is for one
/// site, in the menu's own flat cards.
struct SiteSettingsControls: View {
    let host: String
    /// The page's answers: a private page's never reach the phone's.
    let permissions: SitePermissionStore
    /// The site's own translation rule, in memory on a private page.
    let rules: SiteTranslationRules
    /// Only a page this app can translate is offered the choice.
    let canTranslate: Bool
    /// What blocking kept off this page, said under the switch.
    let blockedCount: Int
    let scheme: ColorScheme
    /// The site's new translation rule, for the page currently open.
    var onTranslationRuleChange: (SiteTranslationRule) -> Void = { _ in }
    /// The page reloads so a changed switch applies to it.
    var onChange: () -> Void

    /// Only the kinds this site asked for, in their usual order.
    private var askedKinds: [SitePermission] {
        let asked = permissions.askedKinds(for: host)
        return SitePermission.allCases.filter { asked.contains($0) }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            SiteBlockingCard(
                host: host,
                blockedCount: blockedCount,
                scheme: scheme,
                onChange: onChange
            )
            // Only a page this app can translate has anything to say here.
            if canTranslate {
                SiteBehaviourCard(
                    host: host,
                    rules: rules,
                    scheme: scheme,
                    onTranslationRuleChange: onTranslationRuleChange
                )
            }
            if !askedKinds.isEmpty {
                SitePermissionCard(host: host, kinds: askedKinds, scheme: scheme, store: permissions)
            }
            // A certificate the reader went past can be taken back here: the
            // next visit to the site stops at the error again.
            if permissions.hasCertificateException(host: host) {
                SiteCertificateCard(host: host, scheme: scheme, store: permissions)
            }
            footer
        }
    }

    private var footer: some View {
        Text("site_settings.footer \(blockingSiteKey(host))")
            .zenFont(13, design: .rounded)
            .foregroundStyle(Color.primary.opacity(0.6))
            .padding(.horizontal, 4)
    }
}

/// The site's blocking, in one card: ads and trackers behind one switch, with
/// what it kept off the page, and how cookie banners are answered here.
private struct SiteBlockingCard: View {
    let host: String
    let blockedCount: Int
    let scheme: ColorScheme
    let onChange: () -> Void

    private var blocker: ContentBlocker { .shared }

    /// The kinds Settings blocks everywhere. They are the only ones this switch
    /// can move: a site turns off what Settings has on, never on what Settings
    /// leaves off. Cookie banners keep their own row.
    private var enabledCategories: [BlockCategory] {
        [BlockCategory.ads, .trackers].filter { blocker.settings.isOn($0) }
    }

    /// The one switch covers every kind Settings blocks: it reads on while any
    /// of them is still on here, and off only once all of them are off.
    private var blocksHere: Bool {
        enabledCategories.contains { blocker.settings.isOn($0, host: host) }
    }

    /// With both kinds off in Settings there is nothing this switch could turn
    /// on or off here.
    private var canChange: Bool {
        blocker.settings.ads || blocker.settings.trackers
    }

    /// What the switch did here, or why it cannot move.
    private var detail: LocalizedStringKey {
        canChange ? "blocking.site.blocked \(blockedCount)" : "blocking.off_in_settings"
    }

    var body: some View {
        VStack(spacing: 0) {
            Toggle(isOn: Binding(get: { blocksHere }, set: setBlocking)) {
                Label {
                    VStack(alignment: .leading, spacing: 1) {
                        Text("blocking.site.ads_and_trackers")
                            .zenFont(16, weight: .medium, design: .rounded)
                        Text(detail)
                            .zenFont(13, design: .rounded)
                            .foregroundStyle(Color.primary.opacity(0.6))
                    }
                    .menuRowText()
                } icon: {
                    Image(systemName: "checkmark.shield")
                        .font(.system(size: 16, weight: .semibold))
                }
                .foregroundStyle(Color.primary)
            }
            .disabled(!canChange)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            // Two lines of text keep the same air above and below as the
            // one-line rows: the row grows with its text, not into a fixed box.
            .frame(minHeight: MiniBrowserChromeMetrics.menuRowMinHeight)

            SiteCardDivider()

            SiteCookieBannerRow(host: host, onChange: onChange)
        }
        .menuCard(scheme)
    }

    /// Every kind Settings blocks moves together, so the page never keeps one
    /// half on. A kind that is off everywhere keeps no site override at all.
    private func setBlocking(_ on: Bool) {
        var settings = blocker.settings
        for category in enabledCategories {
            settings = settings.withSite(category, host: host, on: on)
        }
        blocker.update(settings)
        onChange()
    }
}

/// Cookie banners for this site: the app's answer (Decline or Accept, chosen
/// in Settings) or Off for this site alone. The mode itself stays in Settings,
/// so nothing here reaches other sites.
private struct SiteCookieBannerRow: View {
    let host: String
    let onChange: () -> Void

    private var blocker: ContentBlocker { .shared }
    private var mode: CookieBannerMode { blocker.settings.cookieBannerMode }
    /// Settings has banners handled: only then can this site opt out.
    private var canChange: Bool { mode != .off }
    private var handledHere: Bool { blocker.settings.isOn(.cookieBanners, host: host) }

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "checkmark.seal")
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text("blocking.cookie_banners")
                .zenFont(16, weight: .medium, design: .rounded)
                .menuRowText()
            Spacer(minLength: 8)
            if canChange {
                Menu {
                    option(on: true, title: mode.title)
                    option(on: false, title: CookieBannerMode.off.title)
                } label: {
                    Text(handledHere ? mode.title : CookieBannerMode.off.title)
                        .zenFont(15, design: .rounded)
                        .foregroundStyle(Color.primary.opacity(0.6))
                }
                .fixedSize()
            } else {
                Text("blocking.off_in_settings")
                    .zenFont(13, design: .rounded)
                    .foregroundStyle(Color.primary.opacity(0.6))
                    .multilineTextAlignment(.trailing)
            }
        }
        .foregroundStyle(Color.primary)
        .padding(.horizontal, 16)
        .frame(minHeight: MiniBrowserChromeMetrics.menuRowMinHeight)
    }

    private func option(on: Bool, title: LocalizedStringKey) -> some View {
        Button {
            blocker.update(blocker.settings.withSite(.cookieBanners, host: host, on: on))
            onChange()
        } label: {
            if on == handledHere {
                Label { Text(title) } icon: { Image(systemName: "checkmark") }
            } else {
                Text(title)
            }
        }
    }
}

/// How this site's page is shown: its own translation rule.
private struct SiteBehaviourCard: View {
    let host: String
    let rules: SiteTranslationRules
    let scheme: ColorScheme
    let onTranslationRuleChange: (SiteTranslationRule) -> Void

    var body: some View {
        VStack(spacing: 0) {
            SiteTranslationRow(host: host, rules: rules, onRuleChange: onTranslationRuleChange)
        }
        .menuCard(scheme)
    }
}

/// The hairline between the rows of a site's card.
private struct SiteCardDivider: View {
    var body: some View {
        Rectangle()
            .fill(Color.primary.opacity(0.08))
            .frame(height: 0.5)
            .padding(.leading, 44)
    }
}

/// Whether this site is translated on its own, in the same shape as the other
/// rows of its card: Default follows the switch in Settings.
private struct SiteTranslationRow: View {
    let host: String
    let rules: SiteTranslationRules
    let onRuleChange: (SiteTranslationRule) -> Void

    var body: some View {
        let current = rules.rule(for: host)
        HStack(spacing: 12) {
            Image(systemName: "translate")
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text("browser.translate.site")
                .zenFont(16, weight: .medium, design: .rounded)
                .menuRowText()
            Spacer(minLength: 8)
            Menu {
                option(.default, current: current)
                option(.always, current: current)
                option(.never, current: current)
            } label: {
                Text(Self.title(of: current))
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Color.primary.opacity(0.6))
            }
            .fixedSize()
        }
        .foregroundStyle(Color.primary)
        .padding(.horizontal, 16)
        .frame(minHeight: MiniBrowserChromeMetrics.menuRowMinHeight)
    }

    private func option(_ rule: SiteTranslationRule, current: SiteTranslationRule) -> some View {
        Button {
            rules.set(rule, for: host)
            onRuleChange(rule)
        } label: {
            if rule == current {
                Label { Text(Self.title(of: rule)) } icon: { Image(systemName: "checkmark") }
            } else {
                Text(Self.title(of: rule))
            }
        }
    }

    private static func title(of rule: SiteTranslationRule) -> LocalizedStringKey {
        switch rule {
        case .default: "browser.translate.site.default"
        case .always: "browser.translate.site.always"
        case .never: "browser.translate.site.never"
        }
    }
}

/// The certificate exception the reader gave this site, and the way back: the
/// next visit stops at the certificate error again.
private struct SiteCertificateCard: View {
    let host: String
    let scheme: ColorScheme
    let store: SitePermissionStore

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "exclamationmark.shield")
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text("site_settings.certificate_exception")
                .zenFont(16, weight: .medium, design: .rounded)
                .menuRowText()
            Spacer(minLength: 8)
            Button("site_settings.certificate_forget") {
                store.forgetCertificate(host: host)
            }
            .buttonStyle(.plain)
            .zenFont(15, design: .rounded)
            .foregroundStyle(Color.primary.opacity(0.6))
        }
        .foregroundStyle(Color.primary)
        .padding(.horizontal, 16)
        .frame(minHeight: MiniBrowserChromeMetrics.menuRowMinHeight)
        .menuCard(scheme)
    }
}

/// What the site may ask for, in one card, showing only the kinds it asked for.
/// A remembered answer can be changed, and Ask lets the question come back.
private struct SitePermissionCard: View {
    let host: String
    let kinds: [SitePermission]
    let scheme: ColorScheme
    let store: SitePermissionStore

    var body: some View {
        VStack(spacing: 0) {
            ForEach(Array(kinds.enumerated()), id: \.element) { index, kind in
                if index > 0 {
                    SiteCardDivider()
                }
                SitePermissionRow(host: host, kind: kind, store: store)
            }
        }
        .menuCard(scheme)
    }
}

private struct SitePermissionRow: View {
    let host: String
    let kind: SitePermission
    let store: SitePermissionStore

    var body: some View {
        let current = store.choice(for: kind, host: host)
        HStack(spacing: 12) {
            Image(systemName: kind.symbol)
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text(kind.title)
                .zenFont(16, weight: .medium, design: .rounded)
                .menuRowText()
            Spacer(minLength: 8)
            Menu {
                option(nil, current: current)
                option(.allow, current: current)
                option(.block, current: current)
            } label: {
                Text(Self.title(of: current))
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Color.primary.opacity(0.6))
            }
            .fixedSize()
        }
        .foregroundStyle(Color.primary)
        .padding(.horizontal, 16)
        .frame(minHeight: MiniBrowserChromeMetrics.menuRowMinHeight)
    }

    @ViewBuilder
    private func option(_ choice: SitePermissionChoice?, current: SitePermissionChoice?) -> some View {
        Button {
            store.set(choice, for: [kind], host: host)
        } label: {
            if choice == current {
                Label { Text(Self.title(of: choice)) } icon: { Image(systemName: "checkmark") }
            } else {
                Text(Self.title(of: choice))
            }
        }
    }

    private static func title(of choice: SitePermissionChoice?) -> LocalizedStringKey {
        switch choice {
        case .allow: "site_permission.allow"
        case .block: "site_permission.block"
        case nil: "site_permission.ask"
        }
    }
}
