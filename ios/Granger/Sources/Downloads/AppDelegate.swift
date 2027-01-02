import UIKit
import UserNotifications

/// The app delegate SwiftUI keeps for the one thing it can't do itself (Plan I4 Task 6): the system relaunching the app
/// in the background to deliver the download session's events. Its completion handler is called once they're in.
final class AppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    static var backgroundEvents: (() -> Void)?

    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        UpdateNotifications.register()
        return true
    }

    /// The updates notice (GRA-243) shows while the app is open too.
    func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification) async -> UNNotificationPresentationOptions {
        [.banner, .list]
    }

    @MainActor
    func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        guard response.notification.request.content.categoryIdentifier == UpdateNotifications.id,
              response.actionIdentifier != UpdateNotifications.notNow else { return }
        if response.actionIdentifier == UpdateNotifications.updateAll { Core.shared?.library.askUpdateAll() }
        UpdateNoticeTap.shared.asked = true
    }

    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String, completionHandler: @escaping () -> Void) {
        AppDelegate.backgroundEvents = completionHandler
        Core.shared?.library.backgroundEventsDone = {
            AppDelegate.backgroundEvents?()
            AppDelegate.backgroundEvents = nil
        }
        Core.shared?.library.transfer.connect()
    }
}
