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
    /// The page as the browser shows it now.
    let requestsDesktopSite: Bool
    let zoom: Double
    let canZoomIn: Bool
    let canZoomOut: Bool
    let canResetZoom: Bool
    var onDesktopSiteChange: (Bool) -> Void = { _ in }
    var onZoomIn: () -> Void = {}
    var onZoomOut: () -> Void = {}
    var onZoomReset: () -> Void = {}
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
            SiteBehaviourCard(
                host: host,
                rules: rules,
                canTranslate: canTranslate,
                scheme: scheme,
                requestsDesktopSite: requestsDesktopSite,
                zoom: zoom,
                canZoomIn: canZoomIn,
                canZoomOut: canZoomOut,
                canResetZoom: canResetZoom,
                onDesktopSiteChange: onDesktopSiteChange,
                onZoomIn: onZoomIn,
                onZoomOut: onZoomOut,
                onZoomReset: onZoomReset,
                onTranslationRuleChange: onTranslationRuleChange
            )
            if !askedKinds.isEmpty {
                SitePermissionCard(host: host, kinds: askedKinds, scheme: scheme, store: permissions)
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
                } icon: {
                    Image(systemName: "checkmark.shield")
                        .font(.system(size: 16, weight: .semibold))
                }
                .foregroundStyle(Color.primary)
            }
            .tint(Palette.coral(scheme))
            .disabled(!canChange)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16)
            // Two lines of text keep the same air above and below as the
            // one-line rows: the row grows with its text, not into a fixed box.
            .padding(.vertical, 12)
            .frame(minHeight: 48)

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
        .frame(minHeight: 48)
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

/// How this site's page is shown: its own desktop request, its zoom, and its
/// translation rule.
private struct SiteBehaviourCard: View {
    let host: String
    let rules: SiteTranslationRules
    let canTranslate: Bool
    let scheme: ColorScheme
    let requestsDesktopSite: Bool
    let zoom: Double
    let canZoomIn: Bool
    let canZoomOut: Bool
    let canResetZoom: Bool
    let onDesktopSiteChange: (Bool) -> Void
    let onZoomIn: () -> Void
    let onZoomOut: () -> Void
    let onZoomReset: () -> Void
    let onTranslationRuleChange: (SiteTranslationRule) -> Void

    var body: some View {
        VStack(spacing: 0) {
            desktopRow
            SiteCardDivider()
            zoomRow
            if canTranslate {
                SiteCardDivider()
                SiteTranslationRow(host: host, rules: rules, onRuleChange: onTranslationRuleChange)
            }
        }
        .menuCard(scheme)
    }

    private var desktopRow: some View {
        HStack(spacing: 12) {
            Image(systemName: "laptopcomputer")
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text("browser.desktop_site")
                .zenFont(16, weight: .medium, design: .rounded)
                .lineLimit(2)
            Spacer(minLength: 8)
            Toggle(
                "",
                isOn: Binding(get: { requestsDesktopSite }, set: onDesktopSiteChange)
            )
            .labelsHidden()
            .tint(Palette.coral(scheme))
        }
        .foregroundStyle(Color.primary)
        .padding(.horizontal, 16)
        .frame(minHeight: 48)
        .accessibilityElement(children: .combine)
    }

    /// The same stepper the page menu carried before it moved here.
    private var zoomRow: some View {
        HStack(spacing: 12) {
            Image(systemName: "textformat.size")
                .font(.system(size: 16, weight: .semibold))
                .frame(width: 24)
            Text("browser.page_zoom")
                .zenFont(16, weight: .medium, design: .rounded)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
            Spacer(minLength: 8)
            HStack(spacing: 0) {
                zoomStepButton(systemName: "minus", label: "browser.zoom_out", enabled: canZoomOut, action: onZoomOut)
                Button(action: onZoomReset) {
                    Text(MiniBrowserTools.zoomPercentLabel(zoom))
                        .zenFont(15, weight: .semibold, design: .rounded)
                        .monospacedDigit()
                        .fixedSize()
                        .frame(minWidth: 52)
                        .frame(height: 32)
                        .contentShape(Rectangle())
                }
                .buttonStyle(CardPressStyle())
                .disabled(!canResetZoom)
                .accessibilityLabel(
                    canResetZoom
                        ? Text("browser.zoom_reset")
                        : Text(verbatim: MiniBrowserTools.zoomPercentLabel(zoom))
                )
                zoomStepButton(systemName: "plus", label: "browser.zoom_in", enabled: canZoomIn, action: onZoomIn)
            }
            .padding(2)
            .background(
                Color.primary.opacity(scheme == .dark ? 0.12 : 0.06),
                in: Capsule()
            )
        }
        .foregroundStyle(Color.primary)
        .padding(.horizontal, 16)
        .frame(minHeight: 48)
    }

    private func zoomStepButton(
        systemName: String,
        label: LocalizedStringKey,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 14, weight: .bold))
                .frame(width: 36, height: 32)
                .foregroundStyle(enabled ? Color.primary : Color.secondary.opacity(0.4))
                .contentShape(Rectangle())
        }
        .buttonStyle(CardPressStyle())
        .disabled(!enabled)
        .accessibilityLabel(Text(label))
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
        .frame(minHeight: 48)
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
        .frame(minHeight: 48)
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
