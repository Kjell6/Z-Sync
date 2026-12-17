import SwiftUI

@main
struct ZenCompanionApp: App {
    /// Lets the onboarding hold the phone in portrait while it is up.
    @UIApplicationDelegateAdaptor(OrientationAppDelegate.self) private var appDelegate

    /// Set when the app only hosts the unit tests. The tests build what they
    /// check themselves; the app's own start (the home screen, compiling and
    /// downloading the block lists, the Keychain, the audio session) would
    /// compete with them for WebKit and the main thread, and the simulator
    /// then kills the test host part-way through the suite.
    private static let isHostingTests =
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil

    init() {
        guard !Self.isHostingTests else { return }
        // Before any screen writes preferences: tells an update from a fresh
        // install, so the onboarding opens on the right page.
        FirstLaunch.record()
        #if DEBUG
        StoreScreenshots.prepare()
        #endif
        // A page's audio and video keep going when the app is in the background.
        BackgroundPlayback.configureAudioSession()
    }

    var body: some Scene {
        WindowGroup {
            if Self.isHostingTests {
                Color.clear
            } else {
                HomeView()
                    .task {
                        // Loads the switches and lists, and starts the weekly download.
                        ContentBlocker.shared.start()
                        // Brings the browser's sign-ins back before any page opens.
                        await BrowserSessionCookies.shared.restore()
                    }
                    .task { SupporterStore.shared.start() }
                    #if DEBUG
                    .task { await StoreScreenshots.run() }
                    #endif
            }
        }
    }
}
