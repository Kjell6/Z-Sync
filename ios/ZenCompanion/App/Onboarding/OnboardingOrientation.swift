import SwiftUI
import UIKit

/// The onboarding is portrait-only on the iPhone; the app turns again once it
/// is done. The app delegate hands UIKit whatever `mask` says.
@MainActor
enum OrientationLock {
    static var mask: UIInterfaceOrientationMask = .all

    static func portrait(_ on: Bool) {
        guard UIDevice.current.userInterfaceIdiom == .phone else { return }
        mask = on ? .portrait : .all
        for scene in UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene }) {
            for window in scene.windows {
                window.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            }
            if on {
                scene.requestGeometryUpdate(.iOS(interfaceOrientations: .portrait)) { _ in }
            }
        }
    }
}

final class OrientationAppDelegate: NSObject, UIApplicationDelegate {
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        OrientationLock.mask
    }
}
