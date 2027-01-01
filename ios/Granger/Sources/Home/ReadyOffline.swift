import GrangerCoreKit
import SwiftUI

/// Ready offline (Android's, Plan O3 Task 8) worked out from the last month's reads: the shared ReadyOffline model.
@Observable
final class ReadyOfflineHolder {
    private(set) var ui: ReadyOfflineUi?

    @MainActor
    func load(_ core: Core, recent: RecentStore) async {
        let since = Date().addingTimeInterval(-30 * 24 * 3600)
        let reads = recent.entries.filter { $0.at >= since }.map { ArticleRef(packId: core.pack(for: $0.lang), path: $0.path) }
        ui = (try? await core.library.readyOffline(reads: reads)) ?? nil
    }
}

enum ReadyWords {
    static func subject(_ id: String) -> String {
        ScreenText.strings[Subject.companion.of(id: id)?.labelKey ?? ""] ?? id
    }

    static func eyebrow(_ ui: ReadyOfflineUi) -> String {
        L("Ready offline · your last \(ui.recent) reads")
    }

    static func headline(_ ui: ReadyOfflineUi) -> String {
        L("\(ui.offline) of your \(ui.recent) recent reads work offline")
    }

    static func suggestion(_ s: Suggestion) -> String {
        if s.packId == nil { return L("Keep the \(s.covers) you read · \(QueueWords.bytes(s.bytes))") }
        return s.about ? L("Get \(s.title) · \(QueueWords.bytes(s.bytes)) · covers about \(s.covers) of them") : L("Get \(s.title) · \(QueueWords.bytes(s.bytes)) · covers \(s.covers) of them")
    }
}

/// The bars and the ways to fill the gaps, for Home's card and Outfitting's Your use.
struct ReadyOfflineBody: View {
    let ui: ReadyOfflineUi
    var allSubjects = false
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @State private var note: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Eyebrow(text: ReadyWords.eyebrow(ui))
            Text(ReadyWords.headline(ui)).font(Spectral.medium(26)).foregroundStyle(palette.onSurface)
                .accessibilityIdentifier("ready-headline")
            HStack(spacing: 14) {
                legend(palette.secondary, L("On this phone"))
                legend(palette.tertiary, L("Saved for now"))
                legend(palette.surfaceContainerHighest, L("Online"))
            }
            .font(.caption)
            ForEach(ui.subjects, id: \.subjectId) { bar in subjectBar(bar) }
            ForEach(Array(ui.suggestions.enumerated()), id: \.offset) { _, s in
                Button(ReadyWords.suggestion(s)) { take(s) }
                    .buttonStyle(.bordered)
                    .font(.callout)
            }
            if let note { Text(note).font(.callout).foregroundStyle(palette.tertiary) }
        }
    }

    private func legend(_ color: Color, _ text: String) -> some View {
        HStack(spacing: 4) { RoundedRectangle(cornerRadius: 2).fill(color).frame(width: 10, height: 10); Text(text).foregroundStyle(palette.onSurfaceVariant) }
    }

    private func subjectBar(_ bar: SubjectBar) -> some View {
        let total = max(1, Int(bar.total))
        return VStack(alignment: .leading, spacing: 4) {
            HStack {
                Text(ReadyWords.subject(bar.subjectId)).foregroundStyle(palette.onSurface)
                Spacer()
                Text("\(bar.onPhone + bar.saved) / \(bar.total)").foregroundStyle(palette.onSurfaceVariant)
            }
            .font(.callout)
            GeometryReader { g in
                HStack(spacing: 0) {
                    palette.secondary.frame(width: g.size.width * CGFloat(bar.onPhone) / CGFloat(total))
                    palette.tertiary.frame(width: g.size.width * CGFloat(bar.saved) / CGFloat(total))
                    palette.surfaceContainerHighest
                }
                .clipShape(RoundedRectangle(cornerRadius: 3))
            }
            .frame(height: 8)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(ReadyWords.subject(bar.subjectId)): \(bar.onPhone) on this phone, \(bar.saved) saved for now, \(bar.online) online")
    }

    private func take(_ s: Suggestion) {
        guard let core else { return }
        if let packId = s.packId {
            Task {
                let r = try? await core.library.getPack(id: packId)
                note = r is EnqueueResultNoSpace ? L("Not enough room for \(s.title).") : L("\(s.title) is on its way: see Downloads.")
            }
        } else {
            let refs = s.articles.compactMap { p -> ArticleRef? in
                guard let lang = p.first as? String, let title = p.second as? String else { return nil }
                return ArticleRef(packId: lang, path: title)
            }
            core.library.keepTheRead(articles: refs)
            note = L("Keeping them: each is marked ● when it's on this phone.")
        }
    }
}

/// Home's Ready offline card; See everything on this phone opens Outfitting.
struct ReadyOfflineCard: View {
    let ui: ReadyOfflineUi
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            ReadyOfflineBody(ui: ui)
            NavigationLink(value: Route.outfitting) {
                Text("See everything on this phone").font(.callout.weight(.medium)).foregroundStyle(palette.tertiary)
            }
            .accessibilityIdentifier("ready-see-all")
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surfaceContainer, in: RoundedRectangle(cornerRadius: 16))
    }
}

/// Home with online on and nothing read lately: how much is on the phone, or that nothing is kept yet, and the way to
/// Outfitting (Android's `ready-empty`, GRA-204).
struct ReadyEmptyLine: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(LibraryModel.self) private var library
    @State private var held: Int64?

    var body: some View {
        NavigationLink(value: Route.outfitting) {
            HStack {
                if let held {
                    Text(held > 0 ? L("> \(QueueWords.bytes(held)) here, ready offline.") : L("Everything online, nothing kept yet"))
                        .font(.callout).foregroundStyle(held > 0 ? palette.tertiary : palette.onSurface)
                        .multilineTextAlignment(.leading)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.footnote).foregroundStyle(palette.onSurfaceVariant).accessibilityHidden(true)
            }
            .padding(16)
            .background(palette.surfaceContainer, in: RoundedRectangle(cornerRadius: 16))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("ready-empty")
        .task(id: library.version) {
            guard let core else { return }
            // Follows the pack list: a scan that ends after Home is up doesn't move the library's count.
            for await _ in core.library.packs {
                guard let report = try? await core.library.readinessReport() else { continue }
                held = report.storage.filter { !$0.referencedOnly }.reduce(0) { $0 + $1.bytes }
            }
        }
    }
}

/// Outfitting (Android's, Plan O4): Try Local only, Your use, what's on this phone (kept articles, Saved for now), the
/// knowledge domains (Ready for anything) and storage by source.
struct OutfittingScreen: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(AppSettings.self) private var settings
    @Environment(RecentStore.self) private var recent
    @Environment(\.openRoute) private var openRoute
    @State private var ready = ReadyOfflineHolder()
    @State private var report: ReadinessReport?
    @State private var kept: [KeptArticle] = []
    @State private var updates: [KeptArticle] = []
    @State private var savedBytes: Int64 = 0
    @State private var files: [OutfittingFile] = []
    @State private var expanded: Set<String> = []
    /// Each open source's find field (GRA-166).
    @State private var find: [String: String] = [:]
    @State private var showAllSignals = false

    var body: some View {
        @Bindable var settings = settings
        List {
            Section {
                Toggle(isOn: $settings.localOnly) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Try Local only").font(Spectral.regular(19))
                        Text("See exactly what this phone holds, as with no signal.").font(.callout).foregroundStyle(palette.onSurfaceVariant)
                    }
                }
            }
            if let ui = ready.ui { Section { ReadyOfflineBody(ui: ui).padding(.vertical, 6) } }
            Section(header: heading(L("Kept articles"))) {
                if !updates.isEmpty {
                    HStack {
                        Text(updates.count == 1 ? "1 kept article has a newer version" : "\(updates.count) kept articles have a newer version").foregroundStyle(palette.onSurface)
                        Spacer()
                        Button("Update all") { let u = updates; Task { try? await core?.library.updateKept(articles: u) } }
                            .buttonStyle(.bordered).accessibilityIdentifier("kept-update-all")
                    }
                }
                if kept.isEmpty { Text("No articles kept yet. Keep one from its topic page.").foregroundStyle(palette.onSurfaceVariant) }
                ForEach(kept, id: \.title) { k in
                    Button { openRoute(.topic(lang: k.lang, path: k.title)) } label: {
                        HStack {
                            Text(GrangerCoreEntry.shared.titleOfKey(key: k.title)).foregroundStyle(palette.onSurface)
                            Spacer()
                            Text(QueueWords.bytes(k.bytes)).font(.callout).foregroundStyle(palette.onSurfaceVariant)
                        }
                    }
                    .swipeActions { Button("Remove", role: .destructive) { Task { try? await core?.library.remove(lang: k.lang, title: k.title) } } }
                }
                Text("Saved for now · \(QueueWords.bytes(savedBytes)) of \(QueueWords.bytes(Int64(settings.savedCapMb) * 1024 * 1024))")
                    .foregroundStyle(palette.onSurfaceVariant)
            }
            if let report {
                Section(header: heading(L("Ready for anything")), footer: Text("What a phone needs when nothing else is there.")) {
                    ForEach(report.domains, id: \.id) { d in domainRow(d) }
                    let signals = showAllSignals ? report.signals : Array(report.signals.prefix(Self.shownSignals))
                    ForEach(Array(signals.enumerated()), id: \.offset) { _, signal in signalRow(signal) }
                    if !showAllSignals && report.signals.count > Self.shownSignals {
                        Button("Show all \(report.signals.count)") { showAllSignals = true }.accessibilityIdentifier("outfitting-signals-all")
                    }
                }
                Section(header: heading(L("By source"))) {
                    // Each source lists its own files, checks included, behind a tap, as Android's (Plan I8 G14).
                    let bySource = Swift.Dictionary(grouping: files, by: { $0.source.name })
                    ForEach(report.storage.filter { $0.bytes > 0 || $0.referencedOnly || !(bySource[$0.source.name] ?? []).isEmpty }, id: \.source) { row in
                        sourceRow(row, files: (bySource[row.source.name] ?? []).sorted { $0.title.lowercased() < $1.title.lowercased() })
                    }
                    NavigationLink(value: Route.downloads) { Text("Downloads") }
                }
            }
        }
        .scrollContentBackground(.hidden)
        .background(palette.background)
        .navigationTitle("Outfitting")
        .navigationBarTitleDisplayMode(.inline)
        .task(id: settings.localOnly) {
            guard let core else { return }
            await ready.load(core, recent: recent)
            await reload()
            savedBytes = core.library.savedBytes()
        }
        .task {
            // A Download again, a download finishing or a pack removed elsewhere shows here as it happens.
            guard let core else { return }
            for await _ in core.library.downloads.records { await reload() }
        }
        .task {
            guard let core else { return }
            for await k in core.library.keptArticles { kept = k }
        }
        .task {
            guard let core else { return }
            try? await core.library.checkKeptUpdates()
            for await u in core.library.keptUpdates.updates { updates = u }
        }
    }

    private func heading(_ s: String) -> some View { Text(s).font(Spectral.medium(16)).foregroundStyle(palette.tertiary) }

    private static let shownSignals = 3

    private func reload() async {
        guard let core else { return }
        report = try? await core.library.readinessReport()
        files = (try? await core.library.outfittingFiles()) ?? []
    }

    /// The Kiwix packs for a domain (Android's `onOpenKiwix`): a domain row's tap and a gap's See (Plan I8 G14).
    private func openKiwix(_ domain: String?) {
        openRoute(.source(scope: CatalogScope.kiwix.name, domain: domain, family: nil, bookSet: nil))
    }

    private func domainRow(_ d: DomainCoverage) -> some View {
        let held = QueueWords.bytes(d.installedBytes)
        let essentials = QueueWords.bytes(d.essentialBytes)
        let line: String
        switch d.coverage {
        case .comprehensive: line = L("Comprehensive · \(held)")
        case .basic: line = L("Basic · \(held) of \(QueueWords.bytes(d.comprehensiveBytes))")
        default:
            if d.installedBytes == 0, let note = d.emptyNote { line = note.words }
            else if d.installedBytes > 0 && d.essentialBytes > 0 { line = L("No essentials yet · \(held) held · the essentials are \(essentials)") }
            else if d.installedBytes > 0 { line = L("No essentials yet · \(held) held") }
            else if d.essentialBytes > 0 { line = L("Nothing yet · the essentials are \(essentials)") }
            else { line = L("Nothing yet") }
        }
        let fraction = d.comprehensiveBytes > 0 ? min(1, Double(d.installedBytes) / Double(d.comprehensiveBytes)) : (d.coverage == .comprehensive ? 1 : 0)
        // The whole row opens the domain's Kiwix packs, as Android's; there is no Get here (Plan I8 G14).
        return Button { openKiwix(d.id) } label: {
            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(d.title).foregroundStyle(palette.onSurface)
                    Spacer()
                    Image(systemName: "chevron.right").font(.caption).foregroundStyle(palette.onSurfaceVariant).accessibilityHidden(true)
                }
                ProgressView(value: fraction).tint(palette.secondary)
                Text(line).font(.caption).foregroundStyle(palette.onSurfaceVariant)
                ForEach(Array(d.covers.enumerated()), id: \.offset) { _, c in Text(c.words).font(.caption).foregroundStyle(palette.tertiary) }
            }
            .padding(.vertical, 2)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("outfitting-domain-\(d.id)")
    }

    /// A gap under the domains: a domain with nothing yet and an older pack have See, as on Android.
    @ViewBuilder
    private func signalRow(_ signal: any Signal) -> some View {
        HStack {
            Text(signal.text.words).font(.callout).foregroundStyle(palette.onSurface)
            Spacer()
            if let empty = signal as? SignalEmptyDomain {
                Button("See") { openKiwix(empty.domain) }.buttonStyle(.bordered).accessibilityIdentifier("outfitting-see-\(empty.domain)")
            } else if let stale = signal as? SignalStale {
                Button("See") { openKiwix(stale.domain) }.buttonStyle(.bordered)
            }
        }
    }

    /// A source: its size and count (or "Not stored by Granger"), opening to its files on a tap.
    @ViewBuilder
    private func sourceRow(_ row: StorageRow, files: [OutfittingFile]) -> some View {
        let name = ScreenText.strings[row.source.titleKey] ?? row.source.name
        let open = expanded.contains(row.source.name)
        let trouble = files.filter { OutfittingFiles.shared.REPAIRABLE.contains($0.status) }.count
        let size = QueueWords.bytes(row.bytes)
        let items = row.items   // Int32, as the catalog keys it ("%@ · %d items")
        let counted = L("\(size) · \(items) items")
        let line = row.referencedOnly ? L("Not stored by Granger") : trouble > 0 ? L("\(counted) · \(trouble) need attention") : counted
        Button {
            guard !files.isEmpty else { return }   // nothing to open: shown as Android shows it, not dimmed
            if open { expanded.remove(row.source.name); find[row.source.name] = nil } else { expanded.insert(row.source.name) }
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(name).foregroundStyle(palette.onSurface)
                    Text(line).font(.callout).foregroundStyle(trouble > 0 ? palette.error : palette.onSurfaceVariant)
                }
                Spacer()
                if !files.isEmpty {
                    Image(systemName: open ? "chevron.up" : "chevron.down").foregroundStyle(palette.onSurfaceVariant)
                        .accessibilityLabel(open ? L("Hide \(name)") : L("Show \(name)"))
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("outfitting-source-\(row.source.name)")
        if open {
            // A long list gets a find field (Android's FILES_FILTER_FROM, GRA-166).
            let query = (find[row.source.name] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let shown = query.isEmpty ? files : files.filter { $0.title.range(of: query, options: .caseInsensitive) != nil }
            if files.count > Self.filesFindFrom {
                HStack {
                    Image(systemName: "magnifyingglass").foregroundStyle(palette.onSurfaceVariant).accessibilityHidden(true)
                    TextField("Find a file", text: Binding(get: { find[row.source.name] ?? "" }, set: { find[row.source.name] = $0 }))
                        .autocorrectionDisabled().textInputAutocapitalization(.never)
                        .accessibilityIdentifier("outfitting-find-\(row.source.name)")
                }
                .padding(.leading, 12)
                if shown.isEmpty { Text("Nothing matches that search.").foregroundStyle(palette.onSurfaceVariant).padding(.leading, 12) }
            }
            ForEach(shown, id: \.key) { f in fileRow(f) }
        }
    }

    private static let filesFindFrom = 20

    /// A file under its source: its date and size, its check, and Check and Download again, as Android's.
    private func fileRow(_ f: OutfittingFile) -> some View {
        let checking = f.status != .missing && !f.canVerify && f.status != .notFromCatalog && f.status != .damaged
        let (text, good): (String, Bool) = switch f.status {
        case .verified:
            if let at = f.verifiedAt?.int64Value {
                (L("Verified on \(Date(timeIntervalSince1970: Double(at) / 1000).formatted(date: .abbreviated, time: .omitted))"), true)
            } else { (L("Verified"), true) }
        case .sizeOk: (L("Size is right; not fully checked yet"), true)
        case .incomplete: (L("Incomplete: not all of it downloaded"), false)
        case .corrupted: (L("Corrupted: the contents don't match"), false)
        case .missing: (L("Missing: it isn't on the phone"), false)
        case .damaged: (L("Damaged: it can't be opened"), false)
        default: (L("Added by hand; can't be verified"), true)
        }
        return VStack(alignment: .leading, spacing: 4) {
            Text(f.title).foregroundStyle(palette.onSurface)
            Text([f.snapshotDate.isEmpty ? nil : f.snapshotDate, QueueWords.bytes(f.sizeBytes)].compactMap { $0 }.joined(separator: " · "))
                .font(.caption).foregroundStyle(palette.onSurfaceVariant)
            Text(checking ? L("Checking…") : text).font(.callout).foregroundStyle(good ? palette.onSurfaceVariant : palette.error)
            HStack {
                if f.canVerify {
                    Button("Check") {
                        Task {
                            let check = Task { try? await core?.library.checkOutfittingFile(key: f.key) }
                            try? await Task.sleep(for: .milliseconds(150))
                            await reload()   // shows it checking
                            _ = await check.value
                            await reload()
                        }
                    }
                        .buttonStyle(.bordered).accessibilityIdentifier("outfitting-check")
                }
                if f.canRepair {
                    Button("Download again") { Task { try? await core?.library.repairOutfittingFile(key: f.key); await reload() } }
                        .buttonStyle(.bordered).accessibilityIdentifier("outfitting-repair")
                }
            }
        }
        .padding(.leading, 12)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("outfitting-file-\(f.title)")
    }
}
