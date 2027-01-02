import GrangerCoreKit
import SwiftUI

@main
struct GrangerApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase
    /// `-resetData` (UI tests, debug builds): clean data before the settings below read the defaults (Plan I6 Task 9).
    private let reset = DebugReset.runIfAsked()
    @State private var settings = AppSettings()
    @State private var recent = RecentStore()
    @State private var library = LibraryModel()
    private let core: Core
    /// Read aloud and Listen (Plan I5 Task 8), for every screen.
    @State private var voice: VoiceCenter
    /// The crash log (Plan I7 Task 4): its handlers go in first, so a crash while the rest starts is kept.
    @State private var crashes: CrashLog

    init() {
        GrangerCoreKit.start()
        let core = Core(version: Core.version)
        self.core = core
        let crashes = CrashLog(core: core)
        _crashes = State(initialValue: crashes)
        #if DEBUG
        DebugFeedback.crashIfAsked()
        #endif
        _voice = State(initialValue: VoiceCenter(core: core))
        // The rooms' one-line descriptions, bundled from Android's assets.
        // Plan GX, G21: the phone's region, for the map offer.
        core.library.gxCountryCode = Locale.current.region?.identifier ?? ""
        core.library.roomsJson = { (Bundle.main.url(forResource: "rooms", withExtension: "json")).flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "{}" }
        // Navigation titles in Spectral, as Android's top bars (Plan T1), scaled with Dynamic Type.
        let metrics = UIFontMetrics(forTextStyle: .largeTitle)
        if let large = UIFont(name: "Spectral-SemiBold", size: 34), let inline = UIFont(name: "Spectral-Medium", size: 18) {
            UINavigationBar.appearance().largeTitleTextAttributes = [.font: metrics.scaledFont(for: large)]
            UINavigationBar.appearance().titleTextAttributes = [.font: UIFontMetrics(forTextStyle: .headline).scaledFont(for: inline)]
        }
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(settings)
                .environment(recent)
                .environment(library)
                .environment(\.core, core)
                .environment(\.voice, voice)
                .environment(crashes)
                // The knowledge languages (Settings › Language, onboarding) drive the library's.
                .task { await settings.followKnowledge(core) }
                // Local only flipped in Control Center (Plan I6 Task 8): the app follows.
                .onAppear { settings.followLocalOnly() }
                .task(id: "\(settings.mainLanguage)|\(settings.canFetch)") {
                    library.watch(core)
                    // Get more's catalog: the shared source asks, Swift fetches and verifies (Plan I4 Task 6).
                    core.library.catalogSource.fetch = { [library] refresh in
                        Task { @MainActor in
                            if refresh.boolValue { library.forgetCatalog() }
                            let c = await library.loadCatalog()
                            if let c { core.library.catalog = c } else { core.library.catalogSource.publish(catalog: nil) }
                        }
                    }
                    await library.prepareIndexes(core: core, lang: settings.mainLanguage, allowed: settings.canFetch)
                    // The packs in Documents/Packs, opened and listed (Plan I4 Task 5).
                    try? await core.library.refreshPacks()
                }
                // The study widget's saved copy follows the plan being read (GRA-209).
                .task { await StudyWidgetPublisher.follow(core) }
                .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged).receive(on: RunLoop.main)) { _ in core.study.refresh() }
                .onChange(of: scenePhase) { _, phase in
                    // Packs put in or taken out of Granger's folder in the Files app while away.
                    if phase == .active {
                        settings.refreshLocalOnly()
                        crashes.refresh()
                        Task { try? await core.library.refreshPacks() }
                        voice.music.foregrounded()
                        core.study.refresh()
                    }
                }
                // Each time the app is left, the next daily look is asked for.
                .onChange(of: scenePhase) { _, phase in
                    if phase == .background { UpdateChecks.schedule() }
                }
                .preferredColorScheme(settings.appearance.colorScheme)
                .themed()
        }
        .backgroundTask(.appRefresh(UpdateChecks.task)) {
            await UpdateChecks.schedule()
            await UpdateChecks.run(core: core, library: library, settings: settings)
        }
    }
}

private struct CoreKey: EnvironmentKey {
    static let defaultValue: Core? = nil
}

extension EnvironmentValues {
    var core: Core? {
        get { self[CoreKey.self] }
        set { self[CoreKey.self] = newValue }
    }
}

private struct OpenRouteKey: EnvironmentKey {
    static let defaultValue: (Route) -> Void = { _ in }
}

extension EnvironmentValues {
    /// Pushes a place on the current tab's stack (a link tapped in a page, a search result).
    var openRoute: (Route) -> Void {
        get { self[OpenRouteKey.self] }
        set { self[OpenRouteKey.self] = newValue }
    }
}

/// The tabs (spec §5; Plan I2 builder's call 1): Home, Search, Explore, Library (Plan I5 Task 6) and Listen (Task 8,
/// call 7), with the mini player above the tab bar while the voice is loaded.
/// Each tab keeps its own stack, so swipe-back works. A tab tapped in the tab bar opens at its own start, as Android's rail
/// opens each tool at its landing (Plan I8 F8); tapping the tab you're on goes to its start too.
struct RootView: View {
    @Environment(\.core) private var core
    @Environment(\.voice) private var voice
    enum Tab: Hashable { case home, search, explore, library, listen }
    @State private var tab: Tab = .home
    @State private var homePath: [Route] = []
    @State private var searchPath: [Route] = []
    @State private var explorePath: [Route] = []
    @State private var libraryPath: [Route] = []
    @State private var listenPath: [Route] = []
    @Environment(AppSettings.self) private var settings
    /// The first run (Plan I4 Task 8): once, before the privacy line is seen; finished or skipped, it doesn't come back.
    @State private var debugImported = false
    @State private var debugOldRecorded = false
    @Environment(LibraryModel.self) private var library
    @State private var debugNotice: String?
    @State private var debugVectorsMade = false
    /// `-debugReportSheet YES`: the Report sheet over a made-up Ask reply (Ask is off on the iPhone, as in Android's release).
    #if DEBUG
    @State private var debugReport = UserDefaults.standard.bool(forKey: "debugReportSheet")
    /// `-debugOnlineDefine <word>`: Plan GX G19's online Define sheet over the app, as a book's Define opens it.
    @State private var debugDefine: OnlineDefinition? = UserDefaults.standard.string(forKey: "debugOnlineDefine")
        .flatMap { w in URL(string: "https://en.m.wiktionary.org/wiki/\(w)#English").map { OnlineDefinition(word: w, url: $0) } }
    #endif
    @State private var onboarding = !UserDefaults.standard.bool(forKey: "onboarding.done") && !UserDefaults.standard.bool(forKey: "privacySeen")

    var body: some View {
        tabs
            // A tap on the updates notice (GRA-243): Updates, on Home.
            .onChange(of: UpdateNoticeTap.shared.asked, initial: true) { _, asked in
                guard asked else { return }
                UpdateNoticeTap.shared.asked = false
                tab = .home
                homePath = [.updates]
            }
            // A tap on the study widget: the plan's page on Home.
            .onOpenURL { url in
                guard url == StudySnapshot.link else { return }
                tab = .home
                homePath = [.plan(id: nil)]
            }
            .overlay(alignment: .top) {
                if let debugNotice { Text(debugNotice).font(.caption).padding(6).background(.thinMaterial).accessibilityIdentifier("debug-import-notice")
                    .task { try? await Task.sleep(for: .seconds(8)); self.debugNotice = nil } }
            }
            #if DEBUG
            .overlay(alignment: .bottomLeading) { if DebugPlay.entries != nil { DebugPlayLabel() } }
            .overlay(alignment: .topLeading) { if DebugSystem.on { DebugSystemControls().padding(.top, 60) } }
            #endif
            #if DEBUG
            .sheet(isPresented: $debugReport) {
                ReportFlow(guess: false, sources: 2, report: DebugFeedback.sampleReport)
            }
            .sheet(item: $debugDefine) { d in OnlineDefineSheet(definition: d) }
            #endif
            .modifier(KeepOfferAlert(core: core))
            .fullScreenCover(isPresented: $onboarding) {
                OnboardingScreen { readNow in
                    onboarding = false
                    if readNow { tab = .explore }
                }
            }
    }

    /// The mini player's book or article button (GRA-244): the reader on the tab you're on, so Back returns where you
    /// were, and the page goes to the spoken sentence.
    private func openSpokenPage(_ page: Route) {
        let path: Binding<[Route]> = switch tab {
        case .home: $homePath
        case .search: $searchPath
        case .explore: $explorePath
        case .library: $libraryPath
        case .listen: $listenPath
        }
        path.wrappedValue = SpokenPage.path(path.wrappedValue, opening: page)
        voice?.showSpokenPlace()
    }

    private var tabs: some View {
        TabView(selection: tabTaps) {
            stack($homePath) { HomeScreen() }
                .tabItem { Label("Home", systemImage: "house") }
                .tag(Tab.home)
                .onAppear(perform: debugOpen)
            stack($searchPath) { SearchScreen() }
                .tabItem { Label("Search", systemImage: "magnifyingglass") }
                .tag(Tab.search)
            stack($explorePath, explore: true) { ExploreScreen() }
                .tabItem { Label("Explore", systemImage: "safari") }
                .tag(Tab.explore)
            stack($libraryPath) { LibraryScreen() }
                .tabItem { Label("Library", systemImage: "books.vertical") }
                .tag(Tab.library)
            stack($listenPath) { ListenScreen() }
                .tabItem { Label("Listen", systemImage: "headphones") }
                .tag(Tab.listen)
        }
        .modifier(MiniPlayerAccessory(voice: voice, onOpen: { route in listenPath = route.map { [$0] } ?? []; tab = .listen }, onRead: openSpokenPage))
        .overlay(alignment: .bottom) {
            if let notice = voice?.notice {
                Text(notice).font(.callout).padding(12).background(.thinMaterial, in: RoundedRectangle(cornerRadius: 8)).padding(.bottom, 120)
                    .accessibilityIdentifier("voice-notice")
                    .task { try? await Task.sleep(for: .seconds(4)); voice?.notice = nil }
            }
        }
        // Plan LB F4b: the voice reads on in the iPhone's own meanwhile; Not now keeps it, Settings › Voice offers it later.
        .alert(L("Granger's own voice"), isPresented: Binding(get: { voice?.startOffer.map { !$0.phoneVoiceOnly } ?? false }, set: { if !$0, voice?.startOffer != nil { voice?.voice.startOffers.answer(voice: false, embedder: false) } })) {
            if let o = voice?.startOffer {
                Button(L("Get the voice · \(QueueWords.bytes(o.voiceBytes))")) { voice?.voice.startOffers.answer(voice: true, embedder: false) }
                    .accessibilityIdentifier("lb-offer-voice")
                if o.embedder != nil {
                    Button(L("Voice and search by meaning · \(QueueWords.bytes(o.bothBytes))")) { voice?.voice.startOffers.answer(voice: true, embedder: true) }
                        .accessibilityIdentifier("lb-offer-both")
                }
                Button(L("Not now"), role: .cancel) { voice?.voice.startOffers.answer(voice: false, embedder: false) }
                    .accessibilityIdentifier("lb-offer-later")
            }
        } message: {
            if let o = voice?.startOffer {
                Text((o.embedder != nil
                      ? L("The Owl voice reads aloud more naturally than the phone's voice, and works without internet. Search by meaning can come with it: it finds articles by what they're about, offline.")
                      : L("The Owl voice reads aloud more naturally than the phone's voice, and works without internet.")) + "\n\n" + L("Settings › Voice offers it any time."))
            }
        }
        // Plan GX, G20: a start in a language Granger has no voice for (Spanish today) is told once, plainly, that the
        // iPhone's own voice reads; search by meaning comes with it where that runs.
        .alert(L("Reading in the phone's voice"), isPresented: Binding(get: { voice?.startOffer?.phoneVoiceOnly ?? false }, set: { if !$0, voice?.startOffer != nil { voice?.voice.startOffers.answer(voice: false, embedder: false) } })) {
            if let o = voice?.startOffer, let e = o.embedder {
                Button(L("Get search by meaning · \(QueueWords.bytes(e.sizeBytes))")) { voice?.voice.startOffers.answer(voice: false, embedder: true) }
                    .accessibilityIdentifier("gx-offer-embedder")
            }
            Button(L("OK"), role: .cancel) { voice?.voice.startOffers.answer(voice: false, embedder: false) }
                .accessibilityIdentifier("gx-offer-phone-voice-ok")
        } message: {
            if let o = voice?.startOffer {
                let name = Locale.current.localizedString(forLanguageCode: o.language) ?? o.language
                Text(L("Granger has no voice in \(name) yet, so the phone's own voice reads aloud. You can change it in the phone's settings."))
            }
        }
        // Plan G24: the first Spanish text read with no Spanish voice on the iPhone, once; it waits for the offer above.
        .alert(L("No Spanish voice"), isPresented: Binding(get: { voice?.noVoiceNote != nil && voice?.startOffer == nil }, set: { if !$0, voice?.noVoiceNote != nil { voice?.voice.noVoiceNotes.dismiss() } })) {
            Button(L("OK"), role: .cancel) { voice?.voice.noVoiceNotes.dismiss() }
                .accessibilityIdentifier("g24-no-voice-ok")
        } message: {
            if let n = voice?.noVoiceNote {
                Text(L("This phone has no Spanish voice, so \(n.voiceTitle) reads it. Add one in Settings › Accessibility › Read & Speak › Voices."))
            }
        }
    }

    /// The tab bar's taps (Android's rail: `popBackStack` to the tool's landing): the tapped tab at its start. Tabs
    /// switched in code (the mini player opening Listen at a player, a trail's Explore) set [tab] themselves.
    private var tabTaps: Binding<Tab> {
        Binding(get: { tab }, set: { tapped in
            Self.clear(tapped, home: &homePath, search: &searchPath, explore: &explorePath, library: &libraryPath, listen: &listenPath)
            tab = tapped
        })
    }

    /// Empties [tab]'s stack: the tab shows its start.
    static func clear(_ tab: Tab, home: inout [Route], search: inout [Route], explore: inout [Route], library: inout [Route], listen: inout [Route]) {
        switch tab {
        case .home: home = []
        case .search: search = []
        case .explore: explore = []
        case .library: library = []
        case .listen: listen = []
        }
    }

    #if DEBUG
    private func debugLinks(_ core: Core, bookId: String) async {
        try? await core.library.refreshPacks()
        guard let packs = try? await core.library.packs.first(where: { !$0.isEmpty }),
              let pack = packs.first(where: { $0.status == .ok }),
              let main = core.library.archive(packId: pack.id)?.mainPath,
              let book = try? await core.library.book(id: bookId) else { NSLog("debugLinks: no pack or book"); return }
        let ok = core.library.debugLinks(bookId: bookId, epubPath: book.filePath, href: "OEBPS/c001.xhtml", quote: "Netherfield",
                                         qid: 1_234_567, packId: pack.id, articlePath: main)
        NSLog("debugLinks: %@", ok ? "written" : "failed")
    }
    #endif

    /// Debug builds: `-debugOpen en:Moon` opens that topic page at launch (UI tests and checks use it).
    private func debugOpen() {
        #if DEBUG
        // `-debugOldPack <catalog item id>` with `-debugPack`: that pack counts as an older download of the item, so the
        // `-debugCatalog` listing offers an update. `-debugUpdateCheck YES` then runs the daily check, which the Simulator
        // never schedules.
        if let item = UserDefaults.standard.string(forKey: "debugOldPack"), let core, !debugOldRecorded {
            debugOldRecorded = true
            Task { @MainActor in
                try? await core.library.refreshPacks()
                guard let packs = try? await core.library.packs.first(where: { !$0.isEmpty }),
                      let pack = packs.first(where: { $0.status == .ok }) else { return }
                try? await core.library.debugOldDownload(itemId: item, title: pack.title, filePath: pack.filePath, sizeBytes: pack.sizeBytes)
                if UserDefaults.standard.bool(forKey: "debugUpdateCheck") { await UpdateChecks.run(core: core, library: library, settings: settings) }
            }
        }
        // `-debugVectorWords soup|bread` with `-debugPack` and `-debugEmbedder`: a vector file for the pack's articles on
        // those words, made as the catalog's are, so Best matches search by meaning (Plan I8 G4). The notice says how
        // many passages it holds.
        if let words = UserDefaults.standard.string(forKey: "debugVectorWords"), let core, !debugVectorsMade {
            debugVectorsMade = true
            Task { @MainActor in
                try? await core.library.refreshPacks()
                guard let packs = try? await core.library.packs.first(where: { !$0.isEmpty }),
                      let pack = packs.first(where: { $0.status == .ok }) else { debugNotice = "vectors: 0"; return }
                let out = FileManager.default.temporaryDirectory.appendingPathComponent("debug-meaning.gvec").path
                let rows = try? await core.library.debugWriteVectors(packId: pack.id, words: words.split(separator: "|").map(String.init), out: out)
                debugNotice = "vectors: \(rows?.intValue ?? 0)"
            }
        }
        // `-debugImport <path on the Mac>`: that file is imported as a pick from Files would be, then the Library shows
        // (Plan I5 Task 6; UI tests can't drive the Files picker).
        if let path = UserDefaults.standard.string(forKey: "debugImport"), let core, !debugImported {
            debugImported = true
            tab = .library
            Task { @MainActor in
                let words = await BookImport.runDebug(path: path, core: core)
                NSLog("debugImport: %@", words)
                debugNotice = words
            }
            return
        }
        // `-debugArchiveSample YES`: a born-digital text PDF, made here, filed as a finished archive.org download would be
        // (Plan I5 Task 7: text PDF → e-book), then opened from the shelf. The notice says which the shelf made of it.
        if homePath.isEmpty, UserDefaults.standard.bool(forKey: "debugArchiveSample"), let core, !debugImported {
            debugImported = true
            Task { @MainActor in
                let url = FileManager.default.temporaryDirectory.appendingPathComponent("archive-sample.pdf")
                SampleTextPdf.write(to: url)
                guard let id = try? await core.library.debugArchiveText(pdfPath: url.path, identifier: "fieldbookofropes00hawt",
                                                                        title: SampleTextPdf.title, author: SampleTextPdf.author),
                      let book = try? await core.library.book(id: id) else { debugNotice = "archive: failed"; return }
                debugNotice = "archive: \(book.format == .epub ? "epub" : "pdf")"
                homePath = [.book(id: id)]
            }
            return
        }
        // `-debugScanSample YES`: a scan's OCR text, made in the shared core, filed as archive.org's would be, then opened
        // from the shelf: the e-book shows neither its running heads nor its broken words (GRA-128).
        if homePath.isEmpty, UserDefaults.standard.bool(forKey: "debugScanSample"), let core, !debugImported {
            debugImported = true
            Task { @MainActor in
                guard let id = try? await core.library.debugArchiveScan(),
                      (try? await core.library.book(id: id)) != nil else { debugNotice = "scan: failed"; return }
                debugNotice = "scan: filed"
                homePath = [.book(id: id)]
            }
            return
        }
        // `-debugBook <path on the Mac>`: that EPUB or PDF is imported into the shelf and opened (Plan I5 Task 5).
        if homePath.isEmpty, let path = UserDefaults.standard.string(forKey: "debugBook"), let core {
            Task { @MainActor in
                guard let result = try? await core.library.importBook(path: path, displayName: (path as NSString).lastPathComponent) else { return }
                let opened: String? = switch onEnum(of: result) {
                case let .imported(r): r.bookId
                case let .alreadyThere(r): r.bookId
                default: nil
                }
                // `-debugLinks YES` with `-debugPack`: a reference link in chapter 1 ("Netherfield") to the pack's main
                // page, as a Classic's `.glink` and a QID index would give it (Plan I5 Task 7).
                if let id = opened, UserDefaults.standard.bool(forKey: "debugLinks") { await debugLinks(core, bookId: id) }
                if let opened { homePath = [.book(id: opened)] }
            }
            return
        }
        if homePath.isEmpty, UserDefaults.standard.bool(forKey: "debugWander") { homePath = [.wander(packId: nil, path: nil)]; return }
        // `-debugPackReader YES` with `-debugPack`: the pack's main page in the reader (Plan I5 Task 8's read-aloud tests).
        if homePath.isEmpty, UserDefaults.standard.bool(forKey: "debugPackReader"), let core, !debugImported {
            debugImported = true
            Task { @MainActor in
                try? await core.library.refreshPacks()
                guard let packs = try? await core.library.packs.first(where: { !$0.isEmpty }),
                      let pack = packs.first(where: { $0.status == .ok }),
                      let main = core.library.archive(packId: pack.id)?.mainPath else { NSLog("debugPackReader: no pack"); return }
                homePath = [.packReader(pack: pack.id, path: main, fragment: nil)]
            }
            return
        }
        // `-debugPackPage <path>` with `-debugPack`: that page of the pack in the reader (Plan LB2: a pack page recorded for
        // Continue and History, as reading it does).
        if homePath.isEmpty, let page = UserDefaults.standard.string(forKey: "debugPackPage"), let core, !debugImported {
            debugImported = true
            Task { @MainActor in
                try? await core.library.refreshPacks()
                guard let packs = try? await core.library.packs.first(where: { !$0.isEmpty }),
                      let pack = packs.first(where: { $0.status == .ok }) else { NSLog("debugPackPage: no pack"); return }
                homePath = [.packReader(pack: pack.id, path: page, fragment: nil)]
            }
            return
        }
        // `-debugSource GRANGER` opens that Get more source screen (Granger's own is reached from the Library's shelves).
        if homePath.isEmpty, let scope = UserDefaults.standard.string(forKey: "debugSource") {
            homePath = [.source(scope: scope, domain: nil, family: nil, bookSet: nil)]
            return
        }
        // `-debugRemoteCollection <catalog pack id>`: that book pack's collection before it's kept (Plan LB3 round 3).
        if homePath.isEmpty, let packId = UserDefaults.standard.string(forKey: "debugRemoteCollection") {
            homePath = [.remoteCollection(packId: packId)]
            return
        }
        // `-debugClearSaved YES`: Saved for now empties, so what was read online needs the internet again (GRA-239).
        if UserDefaults.standard.bool(forKey: "debugClearSaved") { core?.library.clearSaved() }
        guard homePath.isEmpty, let spec = UserDefaults.standard.string(forKey: "debugOpen") else { return }
        let parts = spec.split(separator: ":", maxSplits: 1).map(String.init)
        guard parts.count == 2 else { return }
        homePath = [.topic(lang: parts[0], path: parts[1])]
        if UserDefaults.standard.bool(forKey: "debugReader") { homePath.append(.reader(lang: parts[0], path: parts[1], fragment: nil)) }
        #endif
    }

    private func stack<Root: View>(_ path: Binding<[Route]>, explore: Bool = false, @ViewBuilder root: () -> Root) -> some View {
        NavigationStack(path: path) {
            root()
                .navigationDestination(for: Route.self) { route in
                    switch route {
                    case let .topic(lang, p): TopicScreen(lang: lang, path: p)
                    case let .reader(lang, p, fragment): ReaderScreen(lang: lang, path: p, fragment: fragment)
                    case let .packTopic(pack, p): TopicScreen(lang: core?.library.languageOf(packId: pack) ?? "en", path: p, pack: pack)
                    case let .packReader(pack, p, fragment): ReaderScreen(lang: core?.library.languageOf(packId: pack) ?? "en", path: p, fragment: fragment, pack: pack)
                    case let .timeline(packId, p): TimelineScreen(packId: packId, path: p)
                    case .downloads: DownloadsScreen()
                    case .updates: UpdatesScreen()
                    case .getMore: GetMoreScreen()
                    case .outfitting: OutfittingScreen().onAppear { core?.library.keepOffers.outfittingOpened() } // Plan GX, G21
                    case .yourSources: YourSourcesScreen()
                    case let .packFiles(pack): PackFilesScreen(pack: pack)
                    case let .bookPack(pack): BookPackCollection(pack: pack)
                    case let .source(scope, domain, family, bookSet):
                        SourceScreen(scope: CatalogScope.allCases.first { $0.name == scope } ?? .kiwix, domain: domain, family: family, bookSet: bookSet)
                    case let .subject(id): SubjectScreen(subjectId: id)
                    case let .room(subject, facet): RoomScreen(subjectId: subject, facetId: facet)
                    case let .wander(packId, p): WanderScreen(packId: packId, path: p)
                    case let .wanderIn(subject, facet): WanderScreen(subject: subject, facet: facet)
                    case .games: GamesScreen()
                    case let .quiz(subject): GamesScreen(subject: subject)
                    case let .quilt(lang, p): QuiltScreen(lang: lang, path: p)
                    case let .book(id):
                        // A LibreTexts textbook (Plan LB3) opens at its contents in its pack's reader.
                        if let start = core?.library.textbookStart(bookId: id), start.count == 2 {
                            ReaderScreen(lang: "en", path: start[1], fragment: nil, pack: start[0])
                        } else {
                            BookReaderScreen(bookId: id)
                        }
                    case let .collection(id): CollectionScreen(collectionId: id)
                    case let .search(query): SearchScreen(initial: query)
                    case let .bookAt(id, passage): BookReaderScreen(bookId: id, passage: passage)
                    case let .plan(id): PlanScreen(planId: id)
                    case .plans: PlansScreen()
                    case .history: HistoryScreen()
                    case let .remoteCollection(packId): RemoteCollectionScreen(packId: packId)
                    case let .shelf(id): ShelfScreen(shelfId: id).onAppear { core?.library.keepOffers.shelfOpened(shelfId: id) } // Plan GX, G21/G22
                    case let .phoneShelf(id): PhoneShelfScreen(shelfId: id)
                    case .archive: ArchiveScreen()
                    case .voiceSettings: VoiceSettingsScreen()
                    case let .music(id): MusicScreen(collectionId: id)
                    case let .album(key, track, collection): AlbumScreen(albumKey: key, marked: track, collectionId: collection)
                    case let .artist(name, collection): ArtistScreen(name: name, collectionId: collection)
                    case let .genre(name, collection): GenreScreen(name: name, collectionId: collection)
                    case let .musicFolder(p, collection): MusicFolderScreen(path: p, collectionId: collection)
                    case let .playlist(id): PlaylistScreen(playlistId: id)
                    case .musicPlayer: MusicPlayerScreen()
                    case .mediaSettings: MediaSettingsScreen()
                    case let .audiobooks(id): AudiobookShelfScreen(collectionId: id)
                    case let .audiobook(id, chapter): AudiobookScreen(bookId: id, markedChapter: chapter)
                    case .audiobookPlayer: AudiobookPlayerScreen()
                    case .librivox: LibriVoxScreen()
                    case .getMoreAudio: GetMoreScreen(audioOnly: true)
                    case let .archiveAudio(kind): ArchiveScreen(kind: ArchiveKind.allCases.first { $0.name == kind } ?? .music)
                    }
                }
        }
        .environment(\.openRoute) { path.wrappedValue.append($0) }
        // A trail's step (Plan I8 F6): back to it on this stack, or Explore at its start.
        .environment(\.openTrail) { place in
            if place == .explore && !explore {
                explorePath = []
                tab = .explore
            } else {
                path.wrappedValue = TrailPlace.path(path.wrappedValue, to: place)
            }
        }
    }
}

/// The mini player above the tab bar while something is loaded or would resume (iOS 26's bottom accessory; 26.0 has no
/// isEnabled, so the accessory is left off there while there's nothing to show).
private struct MiniPlayerAccessory: ViewModifier {
    let voice: VoiceCenter?
    /// Opens Listen, at a player when given (music's or the audiobook's).
    let onOpen: (Route?) -> Void
    let onRead: (Route) -> Void

    func body(content: Content) -> some View {
        if #available(iOS 26.1, *) {
            content.tabViewBottomAccessory(isEnabled: voice?.miniShown ?? false) { mini }
        } else if voice?.miniShown == true {
            content.tabViewBottomAccessory { mini }
        } else {
            content
        }
    }

    @ViewBuilder private var mini: some View {
        if let voice { MiniPlayer(voice: voice, onOpen: onOpen, onRead: onRead) }
    }
}

/// Plan GX: the one-time offer of the region's map (G21) or WikiMed (G22), with its size (Android's `KeepOfferDialog`).
/// Keep queues it; Not now is the answer too, and it's never asked again.
struct KeepOfferAlert: ViewModifier {
    let core: Core?
    @State private var offer: KeepOffer?

    func body(content: Content) -> some View {
        content
            .task { guard let offers = core?.library.keepOffers else { return }; for await o in offers.offer { offer = o } }
            // A sheet, not an alert, so Keep is a button like the article's Keep (Neal, 2026-12-04). Swiping it away is
            // Not now: it's still the one answer.
            .sheet(isPresented: Binding(get: { offer != nil }, set: { if !$0, let o = offer { answer(o, keep: false) } })) {
                if let o = offer { KeepOfferSheet(offer: o) { keep in answer(o, keep: keep) } }
            }
    }

    private func answer(_ o: KeepOffer, keep: Bool) {
        offer = nil
        core?.library.keepOffers.answer(offer: o, keep: keep)
    }
}

/// Plan GX, G21/G22: the map or WikiMed offered once, with its size.
private struct KeepOfferSheet: View {
    let offer: KeepOffer
    let answer: (Bool) -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(offer.kind == .map ? L("Keep the map of \(offer.title)?") : L("Keep \(offer.title)?"))
                .font(Spectral.medium(22)).foregroundStyle(palette.onSurface)
                .accessibilityAddTraits(.isHeader)
            Text(offer.kind == .map
                 ? L("A kept map works with no signal: streets, paths and places near you.")
                 : L("Medical articles you can read with no signal: illnesses, medicines, first aid."))
                .foregroundStyle(palette.onSurface)
            Text(L("Asked once. Get more has it whenever you want it."))
                .font(.footnote).foregroundStyle(palette.onSurfaceVariant)
            HStack(spacing: 12) {
                Button(L("Keep · \(QueueWords.bytes(offer.bytes))")) { answer(true) }
                    .buttonStyle(.bordered).tint(palette.primary).accessibilityIdentifier("gx-offer-keep")
                Button(L("Not now")) { answer(false) }
                    .accessibilityIdentifier("gx-offer-later")
            }
            .padding(.top, 4)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(24)
        .background(palette.surface)
        .halfSheet([.medium])
    }
}
