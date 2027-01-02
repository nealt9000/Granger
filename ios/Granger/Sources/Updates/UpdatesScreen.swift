import GrangerCoreKit
import SwiftUI

@Observable
final class UpdatesScreenHolder {
    private(set) var ui: UpdatesUi?
    private var owner: OwnedViewModel<UpdatesViewModel>?
    var model: UpdatesViewModel? { owner?.model }

    @MainActor
    func follow(_ core: Core) async {
        let owner = self.owner ?? core.library.updates()
        self.owner = owner
        for await ui in owner.model.ui { self.ui = ui }
    }

    deinit { owner?.close() }
}

/// What's on the phone and out of date (Android's `UpdatesScreen`, over the same model): Update all of what fits, each
/// one alone, and what's already on its way.
struct UpdatesScreen: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @State private var holder = UpdatesScreenHolder()

    var body: some View {
        ScrollView {
            if let ui = holder.ui, ui.loaded {
                VStack(alignment: .leading, spacing: 16) {
                    if ui.rows.isEmpty && ui.updating.isEmpty {
                        Text("Everything is up to date.").foregroundStyle(palette.onSurfaceVariant)
                            .accessibilityIdentifier("updates-none")
                    }
                    if !ui.fitting.isEmpty {
                        Button("Update all (\(QueueWords.bytes(ui.fitting.reduce(0) { $0 + $1.newBytes })))") { holder.model?.updateAll() }
                            .buttonStyle(.borderedProminent)
                            .accessibilityIdentifier("updates-all")
                    }
                    if !ui.rows.isEmpty {
                        Text(ui.wifiOnly ? L("Downloads wait for Wi-Fi. The old version stays until the new one is in.") : L("The old version stays until the new one is in."))
                            .font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                    }
                    ForEach(ui.updating, id: \.itemId) { row in updating(row, waiting: ui.waiting) }
                    ForEach(ui.rows, id: \.update.key) { row in waiting(row) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(16)
            }
        }
        .background(palette.background)
        .navigationTitle("Updates")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            UpdateNotifications.cancel()
            if let core { await holder.follow(core) }
        }
        .alert("Use mobile data?", isPresented: Binding(get: { holder.ui?.confirm != nil }, set: { if !$0 { holder.model?.declined() } })) {
            Button("Download") { holder.model?.confirmed() }
            Button("Not now", role: .cancel) {}
        } message: {
            Text("This downloads \(QueueWords.bytes((holder.ui?.confirm ?? []).reduce(0) { $0 + $1.newBytes })) over a metered connection.")
        }
    }

    private func waiting(_ row: UpdateRow) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: row.update.item.title).font(Spectral.regular(18)).foregroundStyle(palette.onBackground)
                if let more = row.moreNeeded {
                    Text("\(QueueWords.bytes(row.update.newBytes)), needs \(QueueWords.bytes(more.int64Value)) more space")
                        .font(.footnote).foregroundStyle(palette.error)
                } else {
                    Text(verbatim: QueueWords.bytes(row.update.newBytes)).font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                }
            }
            Spacer()
            Button("Update") { holder.model?.update(row: row) }
                .buttonStyle(.bordered)
                .disabled(row.moreNeeded != nil)
                .accessibilityIdentifier("update-\(row.update.item.id)")
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("update-row-\(row.update.item.id)")
    }

    private func updating(_ row: UpdatingRow, waiting: Bool) -> some View {
        HStack {
            NavigationLink(value: Route.downloads) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(verbatim: row.title).font(Spectral.regular(18)).foregroundStyle(palette.onBackground)
                    if row.failed {
                        Text("The update stopped. The old version still works.").font(.footnote).foregroundStyle(palette.error)
                    } else {
                        Text(waiting ? L("Waiting for Wi-Fi") : L("Updating")).font(.footnote).foregroundStyle(palette.onSurfaceVariant)
                        ProgressView(value: Double(min(max(row.fraction, 0), 1)))
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("updating-\(row.itemId)")
            if row.failed {
                Button("Retry") { holder.model?.retry(row: row) }.buttonStyle(.bordered)
            }
        }
    }
}
