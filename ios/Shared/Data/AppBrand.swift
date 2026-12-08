import Foundation

/// The app's name as the UI uses it: the name for the bookmarks and
/// essentials the app keeps itself ("Z-Sync Bookmarks"). Change it here and
/// every label follows. Keep it equal to `CFBundleDisplayName` in both
/// Info.plists.
///
/// Android port: `R.string.app_name` (`res/values/strings.xml`).
enum AppBrand {
    static let name = "Z-Sync"
}
