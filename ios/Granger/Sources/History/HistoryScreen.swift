import GrangerCoreKit
import SwiftUI

/// History and Saved (Android's HistoryScreen): everything opened, newest first, with a filter and Clear history, and the
/// starred articles. While the internet can't be reached, a page that needs it is greyed and says so; a tap offers what it
/// would take.
struct HistoryScreen: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute
    @Environment(\.voice) private var voice
    @Environment(AppSettings.self) private var settings
    @Environment(RecentStore.self) private var recent
    @Environment(LibraryModel.self) private var library
    @State private var model: IosHistory?
    @State private var ui: HistoryUi?
    @State private var saved = false
    @State private var filter = ""
    @State private var online = true
    @State private var confirmingClear = false
    @State private var wouldTake: WouldTake?

    var body: some View {
        VStack(spacing: 0) {
            Picker(selection: $saved) {
                Text("History").tag(false)
                Text("Saved").tag(true)
            } label: { Text("History") }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            if !saved {
                TextField(L("Filter history"), text: $filter)
                    .textFieldStyle(.roundedBorder)
                    .autocorrectionDisabled()
                    .padding(.horizontal, 16)
                    .padding(.bottom, 8)
                    .accessibilityIdentifier("history-filter")
            }
            if let ui {
                let rows = saved ? ui.saved : ui.history
                if rows.isEmpty {
                    Text(emptyWords)
                        .foregroundStyle(palette.onSurfaceVariant)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(16)
                        .accessibilityIdentifier("history-empty")
                    Spacer()
                } else {
                    List(rows, id: \.key) { row in
                        HistoryRowView(
                            row: row, online: online, version: library.version,
                            onOpen: { open(row) },
                            onNeedsInternet: { offer(row) },
                            onUnsave: saved ? { unsave(row) } : nil
                        )
                        .listRowBackground(palette.background)
                    }
                    .listStyle(.plain)
                    .scrollContentBackground(.hidden)
                }
            } else {
                Spacer()
            }
        }
        .background(palette.background)
        .navigationTitle(L("History"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button(L("Clear history"), role: .destructive) { confirmingClear = true }
                } label: { Image(systemName: "ellipsis.circle") }
                .accessibilityLabel("More")
                .accessibilityIdentifier("history-more")
            }
        }
        .alert(L("Clear history?"), isPresented: $confirmingClear) {
            Button("Clear", role: .destructive) { clear() }
            Button("Keep", role: .cancel) {}
        } message: {
            Text("This forgets what you've opened, searched and played.")
        }
        .sheet(item: $wouldTake) { take in
            WouldTakeSheet(take: take).halfSheet([.medium])
        }
        .onAppear {
            guard let core else { return }
            core.library.reachChanged()
            if model == nil { model = core.library.history() }
        }
        .onChange(of: settings.canFetch) { _, _ in core?.library.reachChanged() }
        .onChange(of: filter) { _, text in model?.setFilter(text: text) }
        .task(id: model != nil) {
            guard let model else { return }
            for await next in model.ui { ui = next }
        }
        .task {
            guard let core else { return }
            for await now in core.library.reachable { online = now.boolValue }
        }
    }

    private var emptyWords: String {
        if saved { return L("No saved articles yet. Tap the star while reading to save one.") }
        return filter.trimmingCharacters(in: .whitespaces).isEmpty ? L("Nothing opened yet.") : L("Nothing in History matches.")
    }

    private func open(_ row: HistoryRow) {
        openRoute(row.isBook ? .book(id: row.packId) : .read(packId: row.packId, path: row.path))
    }

    private func offer(_ row: HistoryRow) {
        Task { @MainActor in
            wouldTake = try? await core?.library.wouldTake(packId: row.packId, path: row.path, title: row.title)
        }
    }

    private func unsave(_ row: HistoryRow) {
        Task { @MainActor in try? await core?.library.setSaved(packId: row.packId, path: row.path, title: row.title, saved: false) }
    }

    /// Android stops the voice unless it reads a page that stays; the iPhone keeps no tab through Clear history.
    private func clear() {
        if voice?.ui.now != nil { voice?.voice.player.stop() }
        recent.clear()
        Task { @MainActor in try? await core?.library.clearHistory() }
    }
}

extension HistoryRow {
    var key: String { "\(packId)/\(path)" }
}

extension WouldTake: @retroactive Identifiable {
    public var id: String { "\(packId)/\(path)" }
}

private struct HistoryRowView: View {
    let row: HistoryRow
    let online: Bool
    let version: Int
    let onOpen: () -> Void
    let onNeedsInternet: () -> Void
    let onUnsave: (() -> Void)?
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @State private var opens = true

    private var greyed: Bool { row.available && !row.isBook && !opens }

    var body: some View {
        HStack(spacing: 12) {
            Button {
                if greyed { onNeedsInternet() } else { onOpen() }
            } label: {
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: row.title).font(Spectral.regular(17)).foregroundStyle(palette.onSurface)
                    Text(verbatim: subtitle).font(.footnote)
                        .foregroundStyle(row.available ? palette.onSurfaceVariant : palette.error)
                    if greyed {
                        Text("Needs internet").font(.caption2).foregroundStyle(palette.onSurface)
                    }
                }
                .opacity(greyed ? 0.38 : 1)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(!row.available)
            .accessibilityIdentifier("history-row-\(row.title)")
            if let onUnsave {
                Button(action: onUnsave) { Image(systemName: "trash") }
                    .buttonStyle(.borderless)
                    .accessibilityLabel("Remove from saved")
                    .accessibilityIdentifier("history-unsave-\(row.title)")
            }
        }
        .task(id: "\(row.key)|\(online)|\(version)") {
            guard let core else { return }
            opens = (try? await core.library.opensNow(packId: row.packId, path: row.path))?.boolValue ?? true
        }
    }

    private var subtitle: String {
        let source = row.source ?? (row.isBook ? L("Removed book") : L("Removed pack"))
        return row.available ? source : L("\(source) · not available")
    }
}

/// What it would take to have a page that can't open now (Android's WouldTakeSheet).
struct WouldTakeSheet: View {
    let take: WouldTake
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(L("\(take.title) is online only")).font(Spectral.medium(18))
                .padding(.bottom, 8)
                .accessibilityIdentifier("would-take-title")
            choice(L("Keep it next time you're online · about \(QueueWords.bytes(take.keepBytes))"),
                   L("Granger keeps it as soon as the internet is back."), id: "would-take-keep") {
                core?.library.keepLater(packId: take.packId, path: take.path)
            }
            if let pack = take.pack {
                choice(L("Get \(pack.title) · \(QueueWords.bytes(pack.sizeBytes))"),
                       L("A whole pack that holds it, and much more."), id: "would-take-pack") {
                    Task { @MainActor in _ = try? await core?.library.getPack(id: pack.id) }
                }
            }
            Spacer()
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.background)
    }

    private func choice(_ title: String, _ summary: String, id: String, _ act: @escaping () -> Void) -> some View {
        Button {
            act()
            dismiss()
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                Text(verbatim: title).foregroundStyle(palette.onSurface)
                Text(verbatim: summary).font(.footnote).foregroundStyle(palette.onSurfaceVariant)
            }
            .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier(id)
    }
}
