import BackgroundTasks
import GrangerCoreKit
import UserNotifications

/// The daily look for newer versions (GRA-243): a background refresh task that fetches the catalog and hands it to the
/// shared rules (`UpdateCheck`). iOS picks the moment; with Local only on nothing is asked for.
@MainActor
enum UpdateChecks {
    static let task = "app.granger.updates"

    static func schedule() {
        let request = BGAppRefreshTaskRequest(identifier: task)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 24 * 60 * 60)
        // The Simulator refuses; there the next launch's card is what says so.
        try? BGTaskScheduler.shared.submit(request)
    }

    static func run(core: Core, library: LibraryModel, settings: AppSettings) async {
        settings.refreshLocalOnly()
        // Android's worker waits for an unmetered network too.
        guard settings.canFetch, NetworkPath.shared.unmetered else { return }
        library.watch(core)
        library.forgetCatalog()
        guard let catalog = await library.loadCatalog() else { return }
        core.library.catalog = catalog
        try? await core.library.refreshPacks()
        let allowed = await UpdateNotifications.allowed()
        let wifiOnly = settings.wifiOnly
        try? await core.library.checkUpdates(
            mayNotify: allowed,
            notify: { updates in UpdateNotifications.show(updates, wifiOnly: wifiOnly) },
            clear: { UpdateNotifications.cancel() }
        )
    }
}

/// The one notice that something on the phone is newer now (Android's `UpdateNotifications`), delivered quietly.
enum UpdateNotifications {
    static let id = "updates"
    static let updateAll = "updateAll"
    static let notNow = "notNow"

    static func register() {
        let all = UNNotificationAction(identifier: updateAll, title: L("Update all"), options: [.foreground])
        let later = UNNotificationAction(identifier: notNow, title: L("Not now"), options: [])
        UNUserNotificationCenter.current().setNotificationCategories([
            UNNotificationCategory(identifier: id, actions: [all, later], intentIdentifiers: []),
        ])
    }

    static func status() async -> UNAuthorizationStatus {
        await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
    }

    static func allowed() async -> Bool {
        let status = await status()
        return status == .authorized || status == .provisional
    }

    static func ask() async {
        _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert])
    }

    /// "2 packs have updates", or "2 updates are ready" when not all are packs.
    static func title(_ updates: [PackUpdate]) -> String {
        let count = updates.count
        return PackUpdates.shared.allPacks(updates: updates) ? L("\(count) packs have updates") : L("\(count) updates are ready")
    }

    static func show(_ updates: [PackUpdate], wifiOnly: Bool) {
        let size = QueueWords.bytes(updates.reduce(0) { $0 + $1.newBytes })
        let content = UNMutableNotificationContent()
        content.title = title(updates)
        content.body = wifiOnly ? L("\(size), downloads on Wi-Fi") : L("\(size) to download")
        content.categoryIdentifier = id
        content.interruptionLevel = .passive
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
    }

    static func cancel() {
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [id])
    }
}

/// A tap on the notice, waiting for the app to show the Updates screen.
@Observable
final class UpdateNoticeTap {
    static let shared = UpdateNoticeTap()
    var asked = false
}
