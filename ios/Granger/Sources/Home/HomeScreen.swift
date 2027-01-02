import GrangerCoreKit
import SafariServices
import SwiftUI

/// Home as your desk (Android's Plan O3 Home): the privacy line until it's seen, the index card while the index set
/// comes, then Continue and the Timeline in the order Arrange Home keeps (the same tokens as Android's `HomeLayout`).
/// Ready offline and feeds join with packs (I4); Wander and the games are in Explore's Ways on, as on Android.
struct HomeScreen: View {
    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(AppSettings.self) private var settings
    @Environment(RecentStore.self) private var recent
    @Environment(LibraryModel.self) private var library
    @State private var arrangement = HomeArrangement()
    @State private var timeline = TimelineHolder()
    @State private var showSettings = false
    @State private var arranging = false
    @State private var downloads = DownloadsHolder()
    @State private var ready = ReadyOfflineHolder()
    @State private var feeds = FeedsHolder()
    @State private var updates = UpdatesHolder()
    @State private var addingFeed = false
    @Environment(CrashLog.self) private var crashes
    @State private var showFeedback = false
    /// Plan LB2: each pack's page being read, from the shared History (Continue's rule), and when to read it again.
    @State private var packPages: [ContinueItemPage] = []
    @State private var pagesTick = 0

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                LocalOnlyBanner()
                // After a crash in this build (Android's crash line, Plan F1 part 2 Decision 3).
                if crashes.notice != nil {
                    CrashNoticeRow(onSend: { showFeedback = true }, onDismiss: { crashes.acknowledge() })
                }
                if !settings.privacySeen { PrivacyCard(onSettings: { showSettings = true }) }
                if library.index == .coming { IndexCard() }
                if let s = downloads.summary, s.isActive { DownloadsCard(summary: s) }
                if updates.shown { UpdatesCard(holder: updates) }
                ForEach(downloads.tidy, id: \.key) { offer in TidyOfferCard(offer: offer) }
                ForEach(arrangement.shown(feedIds: (feeds.ui?.feeds ?? []).map(\.feed.id)), id: \.self) { token in
                    switch token {
                    case "today": TodayCard()
                    case "continue": if !recent.entries.isEmpty || !packPages.isEmpty { continueSection }
                    case "timeline": TimelineCard(holder: timeline)
                    case "readiness":
                        if let ui = ready.ui { ReadyOfflineCard(ui: ui) } else if settings.canFetch { ReadyEmptyLine() }
                    case let t where t.hasPrefix("feed:"):
                        if let f = feeds.ui?.feeds.first(where: { "feed:\($0.feed.id)" == t }) { FeedRow(f: f, holder: feeds) }
                    default: EmptyView()
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 32)
        }
        .background(palette.background)
        .navigationTitle("Granger")
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                RecentlyOpenMenu()
                NavigationLink(value: Route.getMore) { Image(systemName: "arrow.down.circle") }.accessibilityLabel("Get more")
                Button { addingFeed = true } label: { Image(systemName: "plus") }.accessibilityLabel("Add feed").accessibilityIdentifier("add-feed")
                Button { arranging = true } label: { Image(systemName: "pencil") }.accessibilityLabel("Arrange Home")
                Button { showSettings = true } label: { Image(systemName: "gearshape") }.accessibilityLabel("Settings")
            }
        }
        .sheet(isPresented: $showSettings) { NavigationStack { SettingsScreen() } }
        .sheet(isPresented: $showFeedback) { NavigationStack { FeedbackSheet(log: crashes) } }
        .sheet(isPresented: $addingFeed) { NavigationStack { AddFeedSheet(holder: feeds) } }
        .sheet(isPresented: $arranging) { NavigationStack { ArrangeHomeScreen(arrangement: arrangement) } }
        .task { if let core { downloads.watch(core); feeds.start(core) } }
        // Watches on, and reads the card's closed marks again on each return.
        .onAppear { if let core { updates.watch(core, library: library) } }
        .task(id: "\(recent.entries.count)|\(library.version)|\(library.index)") { if let core { await ready.load(core, recent: recent) } }
        .task(id: "\(recent.entries.count)|\(library.version)|\(pagesTick)") {
            if let core { packPages = (try? await core.library.packPages()) ?? [] }
        }
        .onAppear { pagesTick += 1 }
        .task(id: "\(library.index)|\(settings.canFetch)") {
            // The timeline starts once the index set is open (a new model then reads it).
            guard let core, library.index == .ready else { return }
            if timeline.model == nil || timeline.ui?.available == false { timeline = TimelineHolder() }
            timeline.start(core: core)
        }
    }

    /// Continue's rows: Wikipedia online's articles and pack pages (Plan LB2 call 6: with the pack's name), newest first.
    private enum ContinueRow: Identifiable {
        case article(RecentStore.Entry)
        case page(ContinueItemPage)
        var id: String { switch self { case let .article(e): "a:\(e.id)"; case let .page(p): "p:\(p.packId)" } }
        var at: Date { switch self { case let .article(e): e.at; case let .page(p): Date(timeIntervalSince1970: Double(p.at) / 1000) } }
    }

    private var continueRows: [ContinueRow] {
        (recent.entries.prefix(10).map(ContinueRow.article) + packPages.map(ContinueRow.page)).sorted { $0.at > $1.at }.prefix(10).map { $0 }
    }

    private var continueSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("Continue").font(Spectral.medium(20, relativeTo: .title3)).foregroundStyle(palette.tertiary)
                .accessibilityAddTraits(.isHeader)
            ForEach(continueRows) { row in
                switch row {
                case let .article(e):
                    NavigationLink(value: Route.topic(lang: e.lang, path: e.path)) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(e.title).font(Spectral.regular(18)).foregroundStyle(palette.onBackground)
                                Text(e.lang == "es" ? "Wikipedia · Español" : "Wikipedia").font(.caption).foregroundStyle(palette.outline)
                            }
                            Spacer()
                            MarkView(lang: e.lang, title: e.path)
                            Image(systemName: "chevron.right").font(.footnote).foregroundStyle(palette.outline)
                        }
                        .padding(.vertical, 6)
                    }
                    .buttonStyle(.plain)
                case let .page(p):
                    NavigationLink(value: Route.packReader(pack: p.packId, path: p.path, fragment: nil)) {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(p.title).font(Spectral.regular(18)).foregroundStyle(palette.onBackground)
                                Text(p.packTitle).font(.caption).foregroundStyle(palette.outline)
                            }
                            Spacer()
                            Image(systemName: "chevron.right").font(.footnote).foregroundStyle(palette.outline)
                        }
                        .padding(.vertical, 6)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("continue-page-\(p.packId)")
                }
                Divider()
            }
        }
        // Its rows keep their own identifiers (a container's would be given to each of them).
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("continue")
    }
}

/// Home's order and what's hidden, kept as Android's `HomeLayout` tokens (UserDefaults), so sections the iPhone doesn't
/// draw yet (Ready offline, feeds) keep their places for when it does.
@Observable
final class HomeArrangement {
    /// The sections the iPhone draws today.
    static let supported: [String] = ["today", "continue", "readiness", "timeline", "feeds"]
    private let defaults = UserDefaults.standard
    private(set) var layout: HomeLayout

    init() {
        let order = UserDefaults.standard.string(forKey: "homeOrder")
        let hidden = (UserDefaults.standard.stringArray(forKey: "homeHidden")).map(Set.init)
        layout = HomeLayout.companion.decode(order: order, hidden: hidden)
    }

    /// Every drawn section in order, hidden ones included.
    var all: [String] { layout.parts(feedIds: []).map(\.token).filter { Self.supported.contains($0) } }
    /// What Home shows, in order.
    var shown: [String] { shown(feedIds: []) }

    /// What Home shows, in order, with the feeds where Arrange Home put them (each `feed:<id>`; at most two, as Android).
    func shown(feedIds: [Int64]) -> [String] {
        layout.visible(feedIds: feedIds.map { KotlinLong(value: $0) }).map(\.token).filter { Self.supported.contains($0) || $0.hasPrefix("feed:") }
    }
    func isHidden(_ token: String) -> Bool { layout.hidden.contains(token) }

    /// Saves [order] (the drawn sections, as arranged) and [hidden]; other tokens keep their places.
    func save(order: [String], hidden: Set<String>) {
        var next = order.makeIterator()
        let merged = layout.order.map { Self.supported.contains($0) ? (next.next() ?? $0) : $0 }
        layout = HomeLayout(order: merged, hidden: hidden.union(layout.hidden.subtracting(Self.supported)))
        defaults.set(layout.order.joined(separator: ","), forKey: "homeOrder")
        defaults.set(Array(layout.hidden), forKey: "homeHidden")
    }

    func reset() {
        layout = HomeLayout(order: HomeLayout.companion.DEFAULT, hidden: [])
        defaults.removeObject(forKey: "homeOrder")
        defaults.removeObject(forKey: "homeHidden")
    }
}

/// Arrange Home (Plan HY): every section as a row, dragged by its handle and switched off to hide it. Nothing is saved
/// until Done; Reset puts back the default.
struct ArrangeHomeScreen: View {
    let arrangement: HomeArrangement
    @Environment(\.dismiss) private var dismiss
    @State private var order: [String] = []
    @State private var hidden: Set<String> = []

    var body: some View {
        List {
            Section {
                ForEach(order, id: \.self) { token in
                    Toggle(isOn: Binding(get: { !hidden.contains(token) }, set: { on in if on { hidden.remove(token) } else { hidden.insert(token) } })) {
                        Text(Self.name(token)).font(Spectral.regular(18))
                    }
                    .accessibilityIdentifier("arrange-\(token)")
                }
                .onMove { order.move(fromOffsets: $0, toOffset: $1) }
            } footer: {
                Text("Drag a section by its handle to move it. Switch one off to hide it from Home.")
            }
        }
        .environment(\.editMode, .constant(.active))
        .navigationTitle("Arrange Home")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Reset") { arrangement.reset(); load() } }
            ToolbarItem(placement: .confirmationAction) {
                Button("Done") { arrangement.save(order: order, hidden: hidden); dismiss() }.accessibilityIdentifier("arrange-done")
            }
        }
        .onAppear(perform: load)
    }

    private func load() {
        order = arrangement.all
        hidden = Set(order.filter(arrangement.isHidden))
    }

    static func name(_ token: String) -> String {
        switch token {
        case "today": L("Today’s reading")
        case "continue": L("Continue")
        case "timeline": L("Timeline")
        default: token
        }
    }
}

/// A plate: a picture with an eyebrow, a title and a line (Android's Explore/Home plates).
struct Plate: View {
    let eyebrow: String
    let title: String
    let text: String
    let image: UIImage?
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let image {
                // A landscape picture fills the plate; a portrait (a person) is shown whole, so no face is cut off.
                if image.size.width >= image.size.height {
                    // An overlay on a fixed box, so a wide picture can't widen the column.
                    Color.clear.frame(maxWidth: .infinity).frame(height: 220)
                        .overlay { Image(uiImage: image).resizable().scaledToFill() }
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                        .accessibilityHidden(true)
                } else {
                    Image(uiImage: image).resizable().scaledToFit()
                        .frame(maxHeight: 300)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .accessibilityHidden(true)
                }
            }
            Text(eyebrow.uppercased()).font(.caption.weight(.semibold)).tracking(1).foregroundStyle(palette.tertiary)
            Text(title).font(Spectral.medium(26, relativeTo: .title)).foregroundStyle(palette.onBackground)
            if !text.isEmpty {
                Text(text).font(Spectral.regular(17)).foregroundStyle(palette.onSurfaceVariant).lineLimit(4)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

/// The privacy line (Plan O5): before anything is asked of Wikipedia.
struct PrivacyCard: View {
    let onSettings: () -> Void
    @Environment(AppSettings.self) private var settings
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Granger now reads online too").font(Spectral.medium(20)).foregroundStyle(palette.onSurface)
            Text("Reading online asks Wikipedia (and other free libraries) for each page, so they see what you open. Granger itself never sees it. You can keep things offline or switch online off any time.")
                .font(.callout).foregroundStyle(palette.onSurfaceVariant)
            HStack {
                Button("OK") { settings.privacySeen = true }.buttonStyle(.borderedProminent).accessibilityIdentifier("privacy-ok")
                Button("Settings", action: onSettings).buttonStyle(.bordered)
            }
        }
        .padding(16)
        .background(palette.surfaceContainer, in: RoundedRectangle(cornerRadius: 12))
        .padding(.top, 8)
    }
}

/// The online index set on its way (Android's index card on Home and Explore, Plan O1 Task 8).
struct IndexCard: View {
    @Environment(\.palette) private var palette

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            ProgressView()
            Text("Explore is getting its index for Wikipedia online (19 MB). Subjects, rooms and eras appear when it's here.")
                .font(.callout).foregroundStyle(palette.onSurfaceVariant)
        }
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(palette.surfaceContainer, in: RoundedRectangle(cornerRadius: 12))
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("index-card")
    }
}
