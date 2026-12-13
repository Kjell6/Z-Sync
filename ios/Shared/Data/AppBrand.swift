import Foundation

/// The app's name as the UI uses it: the name for the bookmarks and
/// essentials the app keeps itself ("Z-Sync Bookmarks"). Change it here and
/// every label follows. Keep it equal to `CFBundleDisplayName` in both
/// Info.plists.
///
/// Android port: `R.string.app_name` (`res/values/strings.xml`).
enum AppBrand {
    static let name = "Z-Sync"

    /// The short home-screen name (`CFBundleDisplayName`), for lines that
    /// must stay on one row, such as the not-affiliated note.
    ///
    /// Android port: the app's label (`AppLabel.kt`).
    static var shortName: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? name
    }
}
