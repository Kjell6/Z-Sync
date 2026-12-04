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
    /// The three-way banner choice replaces its switch in Settings and in the
    /// setup question; Site Settings keeps a switch, which is its off list.
    var showsCookieModePicker = false
    var cookieMode = CookieBannerMode.decline
    var onCookieModeChange: (CookieBannerMode) -> Void = { _ in }
    /// The "Hide ad spaces" switch, shown under the three in Settings only.
    var showsCosmetic = false
    var cosmeticOn = true
    var cosmeticEnabled = true
    var onCosmeticChange: (Bool) -> Void = { _ in }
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
                    Rectangle()
                        .fill(rowHairline)
                        .frame(height: 0.5)
                        .padding(.leading, 44)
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
            .fill(rowInk.opacity(0.15))
            .frame(height: 0.5)
            .padding(.leading, 44)
    }

    private func row(_ category: BlockCategory) -> some View {
        let enabled = isEnabled(category)
        return Toggle(isOn: Binding(get: { isOn(category) }, set: { onChange(category, $0) })) {
            Label {
                VStack(alignment: .leading, spacing: 1) {
                    Text(category.title)
                        .zenFont(16, weight: .medium, design: .rounded)
                    if !enabled {
                        Text("blocking.off_in_settings")
                            .zenFont(13, design: .rounded)
                            .foregroundStyle(rowInk.opacity(0.6))
                    }
                }
            } icon: {
                Image(systemName: category.symbol)
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(rowInk.opacity(0.6))
            }
            .foregroundStyle(rowInk)
        }
        .tint(Palette.coral(scheme))
        .disabled(!enabled)
        .padding(.horizontal, 16)
        .frame(minHeight: 54)
    }

    /// The native menu picker the old cookie banner switch became. Its row
    /// names the choice on the right and explains what that choice does.
    private var cookieModeRow: some View {
        HStack(spacing: 10) {
            Label {
                VStack(alignment: .leading, spacing: 1) {
                    Text("blocking.cookie_banners")
                        .zenFont(16, weight: .medium, design: .rounded)
                    Text(cookieMode.detail)
                        .zenFont(13, design: .rounded)
                        .foregroundStyle(rowInk.opacity(0.6))
                }
            } icon: {
                Image(systemName: "checkmark.seal")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(rowInk.opacity(0.6))
            }
            Spacer(minLength: 8)
            // The menu style only draws its own label in a Form, so the row
            // above carries the name and the picker shows just the choice.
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
        .padding(.horizontal, 16)
        .frame(minHeight: 54)
    }

    private var cosmeticRow: some View {
        Toggle(isOn: Binding(get: { cosmeticOn }, set: onCosmeticChange)) {
            Label {
                VStack(alignment: .leading, spacing: 1) {
                    Text("blocking.cosmetic")
                        .zenFont(16, weight: .medium, design: .rounded)
                    if cosmeticEnabled {
                        Text("blocking.cosmetic_detail")
                            .zenFont(13, design: .rounded)
                            .foregroundStyle(rowInk.opacity(0.6))
                    } else {
                        Text("blocking.off_in_settings")
                            .zenFont(13, design: .rounded)
                            .foregroundStyle(rowInk.opacity(0.6))
                    }
                }
            } icon: {
                Image(systemName: "rectangle.slash")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundStyle(rowInk.opacity(0.6))
            }
            .foregroundStyle(rowInk)
        }
        .tint(Palette.coral(scheme))
        .disabled(!cosmeticEnabled)
        .padding(.horizontal, 16)
        .frame(minHeight: 54)
    }
}

/// The body of the "Content blocking" settings page: the switches for every
/// site and what feeds them. The page title names it, so no header here.
struct ContentBlockingSettingsView: View {
    let scheme: ColorScheme
    private var blocker: ContentBlocker { .shared }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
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
                fill: Palette.cell(scheme)
            )
        }
    }
}

/// "Site Settings" inside the browser menu: the switches for one site. A switch
/// that is off in Settings stays off here, with a note saying so.
struct SiteSettingsControls: View {
    let host: String
    /// The page's answers: a private page's never reach the phone's.
    let permissions: SitePermissionStore
    /// The site's own translation rule, in memory on a private page.
    let rules: SiteTranslationRules
    /// Only a page this app can translate is offered the choice.
    let canTranslate: Bool
    let scheme: ColorScheme
    /// The site's new translation rule, for the page currently open.
    var onTranslationRuleChange: (SiteTranslationRule) -> Void = { _ in }
    /// The page reloads so the new switches apply to it.
    var onChange: () -> Void

    private var blocker: ContentBlocker { .shared }

    var body: some View {
        let site = blockingSiteKey(host)
        VStack(alignment: .leading, spacing: 8) {
            BlockingSwitches(
                scheme: scheme,
                isOn: { blocker.settings.isOn($0, host: host) },
                onChange: { category, on in
                    blocker.update(blocker.settings.withSite(category, host: host, on: on))
                    onChange()
                },
                isEnabled: { blocker.settings.isOn($0) },
                // The menu's own ink: these rows sit on its glass panel.
                ink: .primary
            )

            SitePermissionRows(host: host, store: permissions)

            if canTranslate {
                SiteTranslationRow(host: host, rules: rules, onRuleChange: onTranslationRuleChange)
            }

            Text("site_settings.footer \(site)")
                .zenFont(13, design: .rounded)
                .foregroundStyle(Color.primary.opacity(0.6))
                .padding(.horizontal, 4)
        }
    }
}

/// Whether this site is translated on its own, in the same menu shape as the
/// permission rows: Default follows the switch in Settings.
private struct SiteTranslationRow: View {
    let host: String
    let rules: SiteTranslationRules
    let onRuleChange: (SiteTranslationRule) -> Void

    var body: some View {
        let current = rules.rule(for: host)
        HStack(spacing: 14) {
            Image(systemName: "translate")
                .zenFont(16)
                .foregroundStyle(Color.primary.opacity(0.6))
                .frame(width: 20)
            Text("browser.translate.site")
                .zenFont(16, weight: .medium, design: .rounded)
            Spacer()
            Menu {
                option(.default, current: current)
                option(.always, current: current)
                option(.never, current: current)
            } label: {
                Text(Self.title(of: current))
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Color.primary.opacity(0.6))
            }
        }
        .frame(minHeight: 44)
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

/// What the site may ask for, on the same page as its switches. The menu lets
/// a remembered answer be changed, and Ask lets the site's question come back.
private struct SitePermissionRows: View {
    let host: String
    let store: SitePermissionStore

    var body: some View {
        VStack(spacing: 0) {
            ForEach(SitePermission.allCases) { kind in
                row(kind)
            }
        }
    }

    private func row(_ kind: SitePermission) -> some View {
        let current = store.choice(for: kind, host: host)
        return HStack(spacing: 14) {
            Image(systemName: kind.symbol)
                .zenFont(16)
                .foregroundStyle(Color.primary.opacity(0.6))
                .frame(width: 20)
            Text(kind.title)
                .zenFont(16, weight: .medium, design: .rounded)
            Spacer()
            Menu {
                option(nil, kind: kind, current: current)
                option(.allow, kind: kind, current: current)
                option(.block, kind: kind, current: current)
            } label: {
                Text(Self.title(of: current))
                    .zenFont(15, design: .rounded)
                    .foregroundStyle(Color.primary.opacity(0.6))
            }
        }
        .frame(minHeight: 44)
    }

    @ViewBuilder
    private func option(_ choice: SitePermissionChoice?, kind: SitePermission, current: SitePermissionChoice?) -> some View {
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

/// The setup question: asked once, in front of the first browser the reader
/// opens. Every switch starts on; Continue saves them.
struct ContentBlockingSetupView: View {
    let scheme: ColorScheme
    @State private var choice = ContentBlockingSettings()

    var body: some View {
        VStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    // No badge at the top: the title carries the screen, the
                    // same way the What's New sheet opens on its title.
                    Text("blocking.setup.title")
                        .zenFont(30, weight: .bold, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme))
                        .padding(.bottom, 10)
                    Text("blocking.setup.body")
                        .zenFont(17, design: .rounded)
                        .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                        .padding(.bottom, 24)
                    BlockingSwitches(
                        scheme: scheme,
                        isOn: { choice.isOn($0) },
                        onChange: { category, on in choice = choice.with(category, on: on) },
                        showsCookieModePicker: true,
                        cookieMode: choice.cookieBannerMode,
                        onCookieModeChange: { choice = choice.withCookieBannerMode($0) },
                        fill: Palette.cell(scheme)
                    )
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.top, 28)
            }
            .scrollBounceBehavior(.basedOnSize)

            Button {
                ContentBlocker.shared.answerSetup(choice)
            } label: {
                Text("blocking.setup.continue")
                    .zenFont(17, weight: .semibold, design: .rounded)
                    .frame(maxWidth: .infinity)
                    .frame(minHeight: 56)
                    .foregroundStyle(Palette.onCoral(scheme))
                    .background(Palette.coral(scheme), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
            .buttonStyle(.plain)

            Text("blocking.setup.note")
                .zenFont(13, design: .rounded)
                .foregroundStyle(Palette.ink(scheme).opacity(0.6))
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
                .padding(.top, 14)
        }
        .padding(.horizontal, 24)
        .padding(.bottom, 16)
        // The same centred column as the spaces screen on a wide display.
        .frame(maxWidth: SpacesLayout.maxWidth)
        .frame(maxWidth: .infinity)
        .background(Palette.groupedBackground(scheme).ignoresSafeArea())
        .interactiveDismissDisabled()
    }
}
