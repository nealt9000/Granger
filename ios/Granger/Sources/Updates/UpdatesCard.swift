import GrangerCoreKit
import SwiftUI

/// What Home's updates card shows, followed from the shared `AvailableUpdates`.
@Observable
@MainActor
final class UpdatesHolder {
    private(set) var updates: [PackUpdate] = []
    private var dismissed: Set<String> = []
    private(set) var offersNotices = false
    private var watching: Task<Void, Never>?

    var shown: Bool { PackUpdates.shared.showCard(updates: updates, dismissed: dismissed) }

    func watch(_ core: Core, library: LibraryModel) {
        reread(core)
        guard watching == nil else { return }
        watching = Task { [weak self] in
            // The cached catalog (or today's, when fetching is allowed) is what the phone's files are compared with.
            if let catalog = await library.loadCatalog() { core.library.catalog = catalog }
            for await list in core.library.updatesWaiting {
                self?.updates = list
                await self?.offer(core)
            }
        }
    }

    private func reread(_ core: Core) {
        dismissed = core.library.updatePrefs.dismissed
        Task { await offer(core) }
    }

    /// The card offers notifications once, while the phone hasn't been asked.
    private func offer(_ core: Core) async {
        let prefs = core.library.updatePrefs
        let unasked = await UpdateNotifications.status() == .notDetermined
        offersNotices = unasked && !prefs.offered && prefs.tell
    }

    func dismiss(_ core: Core) {
        dismissed = Set(updates.map(\.key))
        core.library.updatePrefs.dismissed = dismissed
        core.library.updatePrefs.offered = true
        offersNotices = false
    }

    func askForNotices(_ core: Core) {
        core.library.updatePrefs.offered = true
        offersNotices = false
        Task { await UpdateNotifications.ask() }
    }
}

/// "2 packs have updates · 1.4 GB to download": Home's card (Android's `UpdatesCard`). A tap opens Updates.
struct UpdatesCard: View {
    let holder: UpdatesHolder
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .top) {
                NavigationLink(value: Route.updates) {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(UpdateNotifications.title(holder.updates)).font(Spectral.medium(19))
                            .foregroundStyle(palette.onSurface)
                        Text("\(QueueWords.bytes(holder.updates.reduce(0) { $0 + $1.newBytes })) to download")
                            .font(.subheadline).foregroundStyle(palette.onSurfaceVariant)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("updates-card-open")
                Button { if let core { holder.dismiss(core) } } label: { Image(systemName: "xmark") }
                    .buttonStyle(.borderless).foregroundStyle(palette.outline)
                    .accessibilityLabel("Close")
                    .accessibilityIdentifier("updates-card-close")
            }
            if holder.offersNotices {
                Button("Notify me about updates") { if let core { holder.askForNotices(core) } }
                    .buttonStyle(.borderless).font(Spectral.medium(17)).foregroundStyle(palette.primary)
                    .accessibilityIdentifier("updates-offer")
            }
        }
        .padding(16)
        .background(palette.surfaceContainer, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("updates-card")
    }
}
