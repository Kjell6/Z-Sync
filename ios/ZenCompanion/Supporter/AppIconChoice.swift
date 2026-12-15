import UIKit

/// One icon the reader can pick. `id` is also the name of its picture in
/// IconPreviews.xcassets. How to add or swap one: docs/app-icons.md.
struct AppIconChoice: Identifiable, Hashable {
    let id: String
    /// The name iOS knows the icon by. Nil is the app's primary icon.
    let alternateName: String?
    let title: String

    /// Only the primary icon is free; every other one is the thank-you.
    var isFree: Bool { alternateName == nil }

    private static func extra(_ name: String, _ title: String) -> AppIconChoice {
        AppIconChoice(id: name, alternateName: name, title: title)
    }

    static let standard = AppIconChoice(id: "AppIconDefault", alternateName: nil, title: "Classic")

    /// The extra icons, in carousel order. Must match
    /// ASSETCATALOG_COMPILER_ALTERNATE_APPICON_NAMES in project.yml;
    /// `SupporterStoreTests` checks it.
    static let extras: [AppIconChoice] = [
        extra("AppIconHalftone", "Halftone"),
        extra("AppIconClay", "Clay"),
        extra("AppIconASCII", "ASCII"),
        extra("AppIconEmbossed", "Embossed"),
        extra("AppIconSpray", "Spray"),
        extra("AppIconFluted", "Fluted Glass"),
        extra("AppIconGlow", "Glow"),
        extra("AppIconPixel", "Pixel"),
        extra("AppIconPlain", "Plain"),
    ]

    /// What the carousel shows, in order.
    static let all: [AppIconChoice] = [standard] + extras
}

/// The system call behind the picker. iOS shows its own "icon changed" alert
/// after it, which an app must not suppress.
@MainActor
protocol AppIconSwitching {
    var currentName: String? { get }
    func setIcon(named name: String?) async throws
}

struct LiveAppIconSwitcher: AppIconSwitching {
    nonisolated init() {}

    var currentName: String? { UIApplication.shared.alternateIconName }

    func setIcon(named name: String?) async throws {
        try await UIApplication.shared.setAlternateIconName(name)
    }
}
