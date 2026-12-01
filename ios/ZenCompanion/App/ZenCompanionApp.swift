import SwiftUI

@main
struct ZenCompanionApp: App {
    init() {
        // Before any screen writes preferences: tells an update from a fresh
        // install, so only returning readers get release notes.
        WhatsNewStore.recordFirstLaunch()
        // A page's audio and video keep going when the app is in the background.
        BackgroundPlayback.configureAudioSession()
    }

    var body: some Scene {
        WindowGroup {
            HomeView()
                .task {
                    // Loads the switches and lists, and starts the weekly download.
                    ContentBlocker.shared.start()
                    // Brings the browser's sign-ins back before any page opens.
                    await BrowserSessionCookies.shared.restore()
                }
        }
    }
}
