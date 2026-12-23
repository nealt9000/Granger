import GrangerCoreKit
import SwiftUI

/// The shared RemoteCollectionViewModel as SwiftUI sees it.
@Observable
final class RemoteCollectionHolder {
    private(set) var ui: RemoteCollectionUi?
    private var owned: OwnedViewModel<RemoteCollectionViewModel>?
    private var watching: [Task<Void, Never>] = []
    var model: RemoteCollectionViewModel? { owned?.model }

    @MainActor func start(_ core: Core, packId: String, onEvent: @escaping @MainActor (RemoteEvent) -> Void) {
        guard owned == nil else { return }
        let o = core.library.remoteCollectionModel(packEntryId: packId)
        owned = o
        watching = [
            Task { @MainActor [weak self] in for await ui in o.model.ui { self?.ui = ui } },
            Task { @MainActor in for await e in o.model.event { onEvent(e) } },
        ]
    }

    deinit { watching.forEach { $0.cancel() }; owned?.close() }
}

/// A book pack's collection before (or without) the pack (Android's RemoteCollectionScreen, Plan BK): its list read
/// online, each book's mark (on this phone, saved for now, or online), Find, a tap that reads the book from the pack by
/// range (asking first over 50 MB), Keep this book, a reading edition with its Original scan, and Keep the whole
/// collection, the pack's own download.
struct RemoteCollectionScreen: View {
    let packId: String
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.openRoute) private var openRoute
    @State private var holder = RemoteCollectionHolder()
    @State private var filter = ""
    @State private var notice: String?
    @State private var confirmPack = false
    @State private var about = false
    /// A very large pack's sections open one at a time (Plan LB call 10); a search opens them all.
    @State private var opened: Set<String> = []
    @Environment(\.openURL) private var openURL

    var body: some View {
        List {
            if let ui = holder.ui, let model = holder.model {
                header(ui)
                if ui.loading {
                    HStack { Spacer(); ProgressView(); Spacer() }
                } else if ui.noList {
                    // Plan LB3 round 3: offline, or the list didn't come; Keep the whole collection stays in the header.
                    VStack(alignment: .leading, spacing: 8) {
                        Text(BkWords.noList).foregroundStyle(palette.onSurfaceVariant)
                        Button("Retry") { model.retry() }.accessibilityIdentifier("bk-retry")
                    }
                }
                if let k = ui.keeping {
                    Text(L("Keeping \(sectionLabel(k.name)) · \(Int(k.done)) of \(Int(k.total))")).font(.callout.weight(.medium)).foregroundStyle(palette.primary)
                }
                let folding = ui.veryLarge && ui.filter.isEmpty && ui.sections.filter { !$0.name.isEmpty }.count > 1
                ForEach(ui.sections, id: \.name) { section in
                    let open = !folding || section.name.isEmpty || opened.contains(section.name)
                    Section(header: sectionHeader(section, ui, folding: folding, open: open)) {
                        if open { ForEach(section.rows, id: \.key) { row in bookRow(row, model, enabled: ui.opening == nil, packBytes: ui.packHere || ui.packQueued ? 0 : ui.packBytes) } }
                    }
                }
                if ui.veryLarge && !ui.keptRows.isEmpty {
                    Section(header: Text("Kept from this pack").font(Spectral.medium(16)).foregroundStyle(palette.tertiary)) {
                        ForEach(ui.keptRows, id: \.key) { row in
                            Button { model.open(row: row, thenKeep: false) } label: {
                                HStack {
                                    Text("\(row.edition ?? row.title) · \(QueueWords.bytes(row.edition != nil && row.editionBytes > 0 ? row.editionBytes : row.bytes))")
                                        .foregroundStyle(palette.onSurface).lineLimit(1)
                                    Spacer()
                                    Text("Kept").font(.caption.weight(.semibold)).foregroundStyle(palette.primary)
                                }
                            }
                        }
                    }
                    .accessibilityIdentifier("lb-kept-from-pack")
                }
            } else {
                HStack { Spacer(); ProgressView(); Spacer() }
            }
        }
        .scrollContentBackground(.hidden)
        .background(palette.background)
        .navigationTitle(holder.ui?.title ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $filter, prompt: BkWords.filter)
        .onChange(of: filter) { _, f in holder.model?.setFilter(text: f) }
        .task {
            guard let core else { return }
            holder.start(core, packId: packId) { event in
                switch onEnum(of: event) {
                case let .open(o): openRoute(.book(id: o.bookId))
                case let .say(s): notice = s.text.words
                // Plan LB3 round 3: a textbook reads from the kept pack, so its tap offers to keep it, or opens it once here.
                case .askKeepPack: confirmPack = true
                case .openInstalled: openInstalled()
                }
            }
        }
        .overlay(alignment: .bottom) { noticeView }
        .alert(openingTitle, isPresented: Binding(get: { holder.ui?.opening != nil }, set: { _ in })) {
            Button(BkWords.cancel, role: .cancel) { holder.model?.cancel() }
        } message: {
            if let o = holder.ui?.opening, o.total > 0 { Text(o.done > 0 ? BkWords.progress(o.done, o.total) : QueueWords.bytes(o.total)) }
        }
        .alert(bigTitle, isPresented: Binding(get: { holder.ui?.bigAsk != nil }, set: { if !$0 { holder.model?.answerBig(read: false, keep: false) } })) {
            Button(BkWords.keep) { holder.model?.answerBig(read: false, keep: true) }
            Button(BkWords.readNow) { holder.model?.answerBig(read: true, keep: false) }
            Button(BkWords.cancel, role: .cancel) { holder.model?.answerBig(read: false, keep: false) }
        } message: {
            Text(holder.ui?.bigAsk?.overCap == true ? BkWords.bigOverCap : BkWords.bigBody)
        }
        .alert(keepPackTitle, isPresented: $confirmPack) {
            Button(BkWords.keep) { holder.model?.keepWholeCollection() }
            Button(BkWords.cancel, role: .cancel) {}
        } message: {
            // Over the very large line it says the phone's free space (call 5).
            if let ui = holder.ui, ui.veryLarge, let free = ui.freeBytes?.int64Value {
                Text(L("\(ui.title) is \(QueueWords.bytes(ui.packBytes)). This phone has \(QueueWords.bytes(free)) free."))
            }
        }
        .alert(sectionAskTitle, isPresented: Binding(get: { holder.ui?.sectionAsk != nil }, set: { if !$0 { holder.model?.answerSection(keep: false) } })) {
            Button(L("Keep all")) { holder.model?.answerSection(keep: true) }
            Button(BkWords.cancel, role: .cancel) { holder.model?.answerSection(keep: false) }
        } message: {
            if let ask = holder.ui?.sectionAsk {
                if let bytes = ask.bytes?.int64Value {
                    Text(L("They come to \(QueueWords.bytes(bytes)). Each is kept on its own, so you can remove any of them later."))
                } else {
                    Text("This pack doesn't list their sizes, so Granger can't say how much space they need. Each is kept on its own, so you can remove any of them later.")
                }
            }
        }
        .alert(holder.ui?.title ?? "", isPresented: $about) {
            Button("OK", role: .cancel) {}
        } message: {
            if let ui = holder.ui { Text([ui.about, L("This pack is \(QueueWords.bytes(ui.packBytes)), more than most phones hold. Browse it online and keep the books you want, one at a time.")].filter { !$0.isEmpty }.joined(separator: "\n\n")) }
        }
        .toolbar {
            // The very large pack's … menu (G7): its own pages, Keep the whole pack with the free space, About.
            if let ui = holder.ui, ui.veryLarge {
                ToolbarItem(placement: .topBarTrailing) {
                    Menu {
                        if let url = ui.previewUrl.flatMap(URL.init(string:)) { Button("Open the pack's own pages") { openURL(url) } }
                        if !ui.packHere && !ui.packQueued {
                            Button { confirmPack = true } label: {
                                Text("Keep the whole pack…")
                                if let free = ui.freeBytes?.int64Value { Text(L("\(QueueWords.bytes(ui.packBytes)) · this phone has \(QueueWords.bytes(free)) free")) }
                                else { Text(QueueWords.bytes(ui.packBytes)) }
                            }
                            .accessibilityIdentifier("lb-menu-keep-pack")
                        }
                        Button("About this pack") { about = true }
                    } label: { Image(systemName: "ellipsis.circle") }
                    .accessibilityLabel("More")
                    .accessibilityIdentifier("lb-big-more")
                }
            }
        }
    }

    private var keepPackTitle: String {
        guard let ui = holder.ui else { return "" }
        return ui.veryLarge ? L("Keep the whole pack?") : BkWords.keepCollection(ui.packBytes)
    }

    private var sectionAskTitle: String {
        guard let ask = holder.ui?.sectionAsk else { return "" }
        return L("Keep all \(Int(ask.count)) books in \(sectionLabel(ask.name))?")
    }

    /// A section's head: its name, and on a very large pack its count and size (the count alone when the pack lists no
    /// sizes), Keep all, and, while sections fold, a tap opens or closes it (Plan LB call 10).
    @ViewBuilder private func sectionHeader(_ section: RemoteSection, _ ui: RemoteCollectionUi, folding: Bool, open: Bool) -> some View {
        if section.name.isEmpty {
            EmptyView()
        } else if !ui.veryLarge {
            Text(verbatim: sectionLabel(section.name)).font(Spectral.medium(16)).foregroundStyle(palette.tertiary)
        } else {
            let n = section.rows.count
            let sizes = section.rows.map { $0.edition != nil && $0.editionBytes > 0 ? $0.editionBytes : $0.bytes }
            HStack(spacing: 10) {
                Button {
                    if folding { if opened.contains(section.name) { opened.remove(section.name) } else { opened.insert(section.name) } }
                } label: {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: sectionLabel(section.name)).font(.body).foregroundStyle(palette.onSurface)
                            Text(sizes.contains { $0 <= 0 } ? L("\(n) books") : L("\(n) books · \(QueueWords.bytes(sizes.reduce(0, +)))"))
                                .font(.caption).foregroundStyle(palette.onSurfaceVariant)
                        }
                        Spacer()
                        if folding { Image(systemName: open ? "chevron.up" : "chevron.down").foregroundStyle(palette.onSurfaceVariant) }
                    }
                }
                .buttonStyle(.plain)
                .accessibilityValue(folding ? (open ? "Expanded" : "Collapsed") : "")
                // Tester feedback 2026-12-14: the section being kept shows its own progress where Keep all was; one
                // waiting says so; the rest keep their Keep all, which queues behind it.
                if let k = ui.keeping, k.name == section.name {
                    HStack(spacing: 8) {
                        ProgressView(value: k.total > 0 ? Double(k.done) / Double(k.total) : 0).progressViewStyle(.circular).controlSize(.small)
                        Text(L("\(Int(k.done)) of \(Int(k.total))")).font(.callout.weight(.medium)).foregroundStyle(palette.primary)
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("lb-keeping-\(section.name)")
                } else if ui.queued.contains(section.name) {
                    Text(L("Waiting")).font(.callout.weight(.medium)).foregroundStyle(palette.onSurfaceVariant)
                        .accessibilityIdentifier("lb-keeping-\(section.name)")
                } else if let keep = ui.sectionKeeps[section.name] {
                    if keep.count > 0 {
                        Button(L("Keep all")) { holder.model?.askKeepSection(name: section.name) }
                            .buttonStyle(.bordered)
                            .accessibilityIdentifier("lb-keep-all-\(section.name)")
                    } else if !section.rows.isEmpty {
                        Text(L("Kept")).font(.caption.weight(.semibold)).foregroundStyle(palette.primary)
                    }
                }
            }
            .textCase(nil)
            .accessibilityIdentifier("lb-section-\(section.name)")
        }
    }

    private var openingTitle: String { holder.ui?.opening.map { BkWords.opening($0.title) } ?? "" }
    private var bigTitle: String { holder.ui?.bigAsk.map { BkWords.bigTitle($0.bytes) } ?? "" }

    /// The installed pack's own collection, once the whole collection is on this phone.
    private func openInstalled() {
        Task {
            guard let core, let pack = try? await core.library.installedPackOf(packEntryId: packId) else { return }
            if let id = try? await core.library.bookPackCollection(packId: pack) { openRoute(.collection(id: id)) }
        }
    }

    @ViewBuilder private func header(_ ui: RemoteCollectionUi) -> some View {
        Section {
            VStack(alignment: .leading, spacing: 6) {
                Text(ui.provider.isEmpty ? "From Kiwix" : "From Kiwix · \(ui.provider)").font(.callout).foregroundStyle(palette.onSurfaceVariant)
                if ui.total > 0 { Text(BkWords.kept(ui.kept, of: Int(ui.total))).font(.callout).foregroundStyle(palette.onSurfaceVariant) }
                if !ui.online { Text(BkWords.needsInternet).font(.caption).foregroundStyle(palette.onSurfaceVariant) }
                if ui.veryLarge && !ui.packHere {
                    Text(L("This pack is \(QueueWords.bytes(ui.packBytes)), more than most phones hold. Browse it online and keep the books you want, one at a time."))
                        .font(.footnote).foregroundStyle(palette.onTertiaryContainer).padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(palette.tertiaryContainer, in: RoundedRectangle(cornerRadius: 10))
                        .accessibilityIdentifier("lb-big-banner")
                }
                if ui.packHere {
                    HStack {
                        Text("On this phone").font(.callout.weight(.medium)).foregroundStyle(palette.primary)
                        Spacer()
                        Button(BkWords.openCollection) { openInstalled() }
                    }
                } else if ui.packQueued {
                    Text(BkWords.collectionQueued).font(.callout.weight(.medium)).foregroundStyle(palette.primary)
                } else if ui.packBytes > 0 && (!ui.veryLarge || ui.noList) {
                    // With no list there's nothing else to do here, so even a very large pack offers it (asking first).
                    Button(BkWords.keepCollection(ui.packBytes)) { confirmPack = true }
                        .buttonStyle(.bordered)
                        .accessibilityIdentifier("bk-keep-collection")
                }
            }
        }
    }

    private func bookRow(_ row: RemoteBookRow, _ model: RemoteCollectionViewModel, enabled: Bool, packBytes: Int64 = 0) -> some View {
        let kept = row.mark.map { if case .onPhone = onEnum(of: $0) { true } else { false } } ?? false
        let saved = row.mark.map { if case .saved = onEnum(of: $0) { true } else { false } } ?? false
        return Button { model.open(row: row, thenKeep: false) } label: {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 3) {
                    Text(row.title).font(Spectral.regular(18)).foregroundStyle(palette.onSurface).multilineTextAlignment(.leading)
                    if !row.author.isEmpty { Text(row.author).font(.callout).foregroundStyle(palette.onSurfaceVariant) }
                    Text(meta(row, kept: kept, saved: saved)).font(.caption).foregroundStyle(kept ? palette.primary : palette.onSurfaceVariant)
                }
                Spacer()
                if kept {
                    Image(systemName: "checkmark.circle.fill").foregroundStyle(palette.primary).accessibilityLabel(BkWords.keptOnPhone)
                }
            }
        }
        .disabled(!enabled || (!row.readable && row.editionId == nil && row.mark == nil && !row.textbook))
        .contextMenu {
            if row.editionId != nil { Button(BkWords.originalScan) { model.openOriginal(row: row) }.disabled(!row.readable) }
            if kept { Button(BkWords.keptOnPhone) {}.disabled(true) } else { Button(BkWords.keepBook) { model.keep(row: row) } }
            // Keep, two ways (Plan LB): the whole pack beside this book, with its size.
            if packBytes > 0 { Button(L("Keep the whole pack · \(QueueWords.bytes(packBytes))")) { confirmPack = true } }
        }
        .accessibilityIdentifier("bk-row-\(row.key)")
    }

    private func meta(_ row: RemoteBookRow, kept: Bool, saved: Bool) -> String {
        // Plan LB3 round 3: a textbook says its pages and, before the pack is kept, that keeping it is how to read it.
        if row.textbook { return [L("\(Int(row.pages)) pages"), row.mark == nil ? L("Keep the pack to read it") : nil].compactMap { $0 }.joined(separator: " · ") }
        if row.edition != nil { return [BkWords.readingEdition, row.editionBytes > 0 ? QueueWords.bytes(row.editionBytes) : nil].compactMap { $0 }.joined(separator: " · ") }
        let size = QueueWords.bytes(row.bytes)
        if kept { return L("\(size) · On this phone") }
        if saved { return L("\(size) · Saved for now") }
        return BkWords.online(size)
    }

    @ViewBuilder private var noticeView: some View {
        if let notice {
            Text(notice).font(.callout).foregroundStyle(palette.inverseOnSurface).padding(12)
                .background(palette.inverseSurface, in: RoundedRectangle(cornerRadius: 8)).padding(16)
                .task(id: notice) { try? await Task.sleep(for: .seconds(4)); if self.notice == notice { self.notice = nil } }
        }
    }
}

/// Plan BK's words (Android's strings_bookshelf.xml).
enum BkWords {
    static let everyCollection = L("Every collection")
    static let everyCollectionSub = L("Open any book online. Keep what you want on this phone.")
    static func keepCollection(_ bytes: Int64) -> String { L("Keep the whole collection · \(QueueWords.bytes(bytes))") }
    static let collectionQueued = L("Coming to this phone")
    static let keepBook = L("Keep this book")
    static let keptOnPhone = L("Kept on this phone")
    static func online(_ size: String) -> String { L("\(size) · online") }
    static func opening(_ title: String) -> String { L("Opening \(title)…") }
    static func progress(_ done: Int64, _ total: Int64) -> String { L("\(QueueWords.bytes(done)) of \(QueueWords.bytes(total))") }
    static let cancel = L("Cancel")
    static func bigTitle(_ bytes: Int64) -> String { L("This book is \(QueueWords.bytes(bytes))") }
    static let bigBody = L("Reading it online saves it for now; keep it to have it offline for good.")
    static let bigOverCap = L("It's bigger than Saved for now, so it goes when you close it unless you keep it.")
    static let readNow = L("Read now")
    static let keep = L("Keep")
    static let filter = L("Find in this collection")
    static let noList = L("This collection's list isn't online. Keep the whole collection to read it.")
    static let needsInternet = L("Needs internet to open its books.")
    static let readingEdition = L("Reading edition")
    static let originalScan = L("Original scan")
    static let openCollection = L("Open the collection")
    static func kept(_ kept: Int32, of total: Int) -> String { L("\(kept) of \(total) kept") }
    static let couldntOpen = L("Couldn't open that book just now.")
}
