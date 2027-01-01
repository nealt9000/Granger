import GrangerCoreKit
import SwiftUI

/// The full article (Android's reader for an online Wikipedia page): the page in Granger's look, Contents, text size,
/// and a tap in the middle of the page to hide or show the bars.
struct ReaderScreen: View {
    let lang: String
    let path: String
    let fragment: String?
    /// A pack's id for a pack article (Plan I4 Task 5); nil for Wikipedia online in [lang].
    var pack: String? = nil

    @Environment(\.core) private var core
    @Environment(\.palette) private var palette
    @Environment(\.colorScheme) private var scheme
    @Environment(AppSettings.self) private var settings
    @Environment(RecentStore.self) private var recent
    @Environment(\.openRoute) private var openRoute
    @State private var model = ReaderModel()
    @State private var controller = PageController()
    @State private var chrome = true
    @State private var showContents = false
    /// On a textbook's page or contents (Plan LB3 round 2), Contents lists the book, read afresh as it opens.
    @State private var book: TextbookContents?
    @State private var showText = false
    /// What the library holds about the article (Plan LL1 Task 9): its book, In your books, the author's books.
    @State private var footer: ArticleFooter?
    @State private var showFooter = false

    /// A pack article's title from its entry (its path is no title: `based.cooking/bread.html`).
    @State private var packTitle: String?
    @State private var problem: String?
    @Environment(\.voice) private var voice
    /// The page follows the voice's sentence until the reader scrolls it (Android's following).
    @State private var following = true
    /// The pack the article is read from: its own, or Wikipedia online's for [lang].
    private var packId: String { pack ?? core?.pack(for: lang) ?? "" }
    private var readKey: String { "pack:\(packId)/\(path)" }
    private var readingThisPage: Bool { voice?.ui.now?.sourceKey == readKey }
    /// Where a link to another page goes: Wikipedia's topic page, a pack article's topic page, or, for a LibreTexts
    /// textbook's page or contents (Plan LB3), the reader, as a book turns its pages. Any link from a textbook's page
    /// or contents stays in the reader too, its fragment kept: "Open the pack's own site" and a link to a page outside
    /// the books (`../index.html#/<path>`) open the pack's site there, as Android loads them in place (round 1).
    private func linkRoute(_ linkPack: String, _ p: String, _ fragment: String?) -> Route {
        guard pack != nil else { return .topic(lang: lang, path: p) }
        let textbook = core?.library.isTextbookPath(path: p) == true || core?.library.isTextbookPath(path: path) == true
        if textbook { return .read(packId: linkPack, path: p, fragment: fragment) }
        return .article(packId: linkPack, path: p)
    }

    private var title: String { packTitle ?? GrangerCoreEntry.shared.titleOfKey(key: path) }
    /// A LibreTexts textbook's page or contents (Plan LB3): its Contents is the book's.
    private var isTextbook: Bool { pack != nil && core?.library.isTextbookPath(path: path) == true }

    var body: some View {
        Group {
            if let core {
                ArticleWebView(
                    pack: pack ?? core.pack(for: lang), path: path, fragment: fragment,
                    source: model.tracking(core), textScale: settings.textScale, dark: scheme == .dark,
                    ownLook: settings.wikiOwnLook, controller: controller,
                    onToggleChrome: { withAnimation(.easeInOut(duration: 0.2)) { chrome.toggle() } },
                    // Plan I8 G1: a new page comes with the bars, so its Back is there (a tap that opened it in a
                    // pack's script-drawn list also hid them).
                    onPageChanged: { if !chrome { withAnimation(.easeInOut(duration: 0.2)) { chrome = true } } },
                    onOpenArticle: { linkPack, p, fragment in
                        // A pack's PDF or EPUB opens in Granger's reader (Plan I5 Task 5), not as an article.
                        if pack != nil, Self.isDocument(p) { openDocument(pack: linkPack, path: p); return }
                        openRoute(linkRoute(linkPack, p, fragment))
                    },
                    // Recently open lists Wikipedia online's articles (a pack article's place there comes with the shelf, I5).
                    onLoaded: {
                        if pack == nil {
                            recent.add(lang: lang, path: path, title: title)
                            // History (Android's tabs put it there); a pack page's goes in below, once it has its title.
                            let (id, p, t) = (packId, path, title)
                            Task { try? await core.library.pageOpened(packId: id, path: p, title: t) }
                        } else { restorePlace() }
                        markSentence()
                    },
                    onUserScroll: { if readingThisPage { following = false } },
                    onReadFromHere: { readFromHere() }
                )
                .ignoresSafeArea(edges: chrome ? [] : .all)
            }
        }
        .background(palette.background)
        .overlay(alignment: .bottom) {
            if chrome, let footer { ArticleFooterCard(footer: footer) { showFooter = true }.transition(.opacity) }
        }
        .navigationTitle(title)
        .packDocumentProblem($problem)
        // The sentence being read, marked on the page and followed (Android's ReadAloudScript mark).
        .onChange(of: voice?.progress) { markSentence() }
        .onChange(of: readingThisPage) { markSentence() }
        .onChange(of: voice?.spotAsks) { if readingThisPage { following = true; markSentence() } }
        .task(id: path) {
            guard let core else { return }
            let found = try? await core.library.articleFooter(packId: pack ?? core.pack(for: lang), path: path)
            footer = (found?.isEmpty ?? true) ? nil : found
        }
        .sheet(isPresented: $showFooter) {
            if let footer {
                ArticleFooterSheet(footer: footer) { id in
                    showFooter = false
                    openRoute(.book(id: id))
                } onOpenPassage: { id, m in
                    showFooter = false
                    openRoute(.bookAt(id: id, passage: BookPassage(href: m.href, quote: m.quote, before: m.before)))
                }
                .halfSheet([.medium, .large])
            }
        }
        .task(id: pack) {
            guard let core, let pack else { return }
            let p = path
            packTitle = await Task.detached { core.library.textbookTitle(packId: pack, path: p) ?? core.library.archive(packId: pack)?.entry(path: p)?.title }.value.flatMap { $0.isEmpty ? nil : $0 }
            // Plan LB2: a pack page goes into History, as Android's tabs put it there, for Home and Library Continue.
            try? await core.library.pageOpened(packId: pack, path: p, title: title)
        }
        .onDisappear { savePlace() }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar(chrome ? .visible : .hidden, for: .navigationBar, .tabBar)
        .statusBarHidden(!chrome)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                listenButton
                Button { openContents() } label: { Image(systemName: "list.bullet") }
                    .accessibilityLabel("Contents")
                    .accessibilityIdentifier("reader-contents")
                    .disabled(model.headings.isEmpty && !isTextbook)
                // Online, Find in page is in the ⋯ menu with Keep (Android's ⋯): a sixth button would push the star out of the bar.
                if pack != nil {
                    Button { controller.find() } label: { Image(systemName: "magnifyingglass") }
                        .accessibilityLabel("Find in page")
                }
                Button { showText = true } label: { Image(systemName: "textformat.size") }
                    .accessibilityLabel("Text settings")
                SaveButton(packId: packId, path: path, title: title)
                if pack == nil { ReaderMoreMenu(lang: lang, title: path) { controller.find() } }
            }
        }
        .sheet(isPresented: $showContents) {
            if let book {
                // The book's chapters and sections (Plan LB3 round 2): a tap opens that page in the reader, as a link does.
                TextbookContentsSheet(book: book) { row in
                    showContents = false
                    openRoute(.read(packId: packId, path: row.path, fragment: nil))
                }
                .halfSheet([.medium, .large])
            } else {
                ContentsSheet(headings: model.headings) { anchor in
                    showContents = false
                    controller.scroll(to: anchor)
                }
                .halfSheet([.medium, .large])
            }
        }
        .sheet(isPresented: $showText) {
            TextSizeSheet().halfSheet([.height(330)])
        }
    }
}

@Observable
final class ReaderModel {
    var headings: [Heading] = []

    /// The page source, wrapped so the page's HTML, as served, gives Contents its sections (no second fetch).
    func tracking(_ source: PageSource) -> PageSource {
        TrackingSource(inner: source) { [weak self] html in
            let found = GrangerCoreEntry.shared.headings(html: html)
            Task { @MainActor in self?.headings = found }
        }
    }
}

/// Passes requests through, and hands the first HTML page it serves to [onPage].
private final class TrackingSource: PageSource {
    let inner: PageSource
    let onPage: (String) -> Void
    private var seen = false
    private let lock = NSLock()

    init(inner: PageSource, onPage: @escaping (String) -> Void) {
        self.inner = inner
        self.onPage = onPage
    }

    func item(pack: String, path: String) -> (data: Data, mimeType: String)? {
        let got = inner.item(pack: pack, path: path)
        if let got, got.mimeType.hasPrefix("text/html") {
            lock.lock(); let first = !seen; seen = true; lock.unlock()
            if first { onPage(String(decoding: got.data, as: UTF8.self)) }
        }
        return got
    }
}

/// A textbook's Contents (Plan LB3 round 2; Android's TextbookContentsPanel): the book's chapters and sections, a ✓ on
/// the read ones, the page open marked and scrolled to. The page's own headings aren't listed: its pages are the sections.
struct TextbookContentsSheet: View {
    let book: TextbookContents
    let onPick: (TextbookContentsRow) -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        NavigationStack {
            ScrollViewReader { proxy in
                List {
                    Section {
                        ForEach(book.rows, id: \.pageId) { row in
                            Button { onPick(row) } label: {
                                HStack(spacing: 8) {
                                    Text(row.title)
                                        .font(row.depth == 0 ? Spectral.medium(17) : .body)
                                        .fontWeight(row.current ? .bold : nil)
                                        .foregroundStyle(palette.onSurface)
                                        .multilineTextAlignment(.leading)
                                    Spacer(minLength: 0)
                                    if row.read { Text(verbatim: "✓").foregroundStyle(palette.primary) }
                                }
                                .padding(.leading, CGFloat(min(Int(row.depth), 3)) * 14)
                            }
                            .listRowBackground(row.current ? palette.secondaryContainer : palette.surface)
                            .accessibilityElement(children: .ignore)
                            .accessibilityLabel(row.title)
                            .accessibilityValue(Self.state(row))
                            .accessibilityAddTraits(row.current ? [.isButton, .isSelected] : .isButton)
                            .accessibilityIdentifier("textbook-row-\(row.pageId)")
                            .id(row.pageId)
                        }
                    } header: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(verbatim: book.bookTitle).font(Spectral.medium(18)).foregroundStyle(palette.primary).textCase(nil)
                            Text(L("{read} of {total} pages read").replacingOccurrences(of: "{read}", with: "\(book.pagesRead)")
                                .replacingOccurrences(of: "{total}", with: "\(book.total)"))
                                .font(.footnote).foregroundStyle(palette.onSurfaceVariant).textCase(nil)
                        }
                    }
                }
                .onAppear {
                    let i = Int(book.currentIndex)
                    if i >= 0 { proxy.scrollTo(book.rows[i].pageId, anchor: .center) }
                }
            }
            .accessibilityIdentifier("textbook-contents")
            .navigationTitle("Contents")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    /// What VoiceOver says after a row's title: the page open, and read.
    static func state(_ row: TextbookContentsRow) -> String {
        [row.current ? L("Current page") : nil, row.read ? L("Already read") : nil].compactMap { $0 }.joined(separator: ", ")
    }
}

/// Contents: the article's sections, tap to go there.
struct ContentsSheet: View {
    let headings: [Heading]
    let onPick: (String) -> Void

    var body: some View {
        NavigationStack {
            List(headings, id: \.anchor) { h in
                Button { onPick(h.anchor) } label: {
                    Text(h.title)
                        .font(h.level == 2 ? Spectral.medium(18) : .body)
                        .padding(.leading, h.level == 3 ? 16 : 0)
                }
            }
            .navigationTitle("Contents")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

/// Text size (Android's Aa): 80 % to 200 %, and Wikipedia's own look.
struct TextSizeSheet: View {
    @Environment(AppSettings.self) private var settings

    var body: some View {
        @Bindable var settings = settings
        VStack(alignment: .leading, spacing: 16) {
            Text("Text size").font(Spectral.medium(20))
            HStack {
                Image(systemName: "textformat.size.smaller")
                Slider(value: $settings.textScale, in: 0.8...2.0, step: 0.1)
                    .accessibilityValue("\(Int((settings.textScale * 100).rounded())) percent")
                Image(systemName: "textformat.size.larger")
            }
            Text("\(Int((settings.textScale * 100).rounded())) %").font(.footnote).foregroundStyle(.secondary)
            // Plan I8 G15: kept wiki pages (and Wikipedia online) in Wikipedia's own colours; off, the app's theme.
            Toggle(isOn: $settings.wikiOwnLook) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Wikipedia's own look")
                    Text("Wiki pages in Wikipedia's colours, not the reader's theme").font(.footnote).foregroundStyle(.secondary)
                }
            }
            .accessibilityIdentifier("wiki-own-look")
        }
        .padding(24)
    }
}

extension ReaderScreen {
    /// Contents: on a textbook's page, its book's chapters and sections (Plan LB3 round 2), read as the sheet opens so
    /// the pages read since show; on any other page (or a textbook pack's page in no book), the page's sections.
    func openContents() {
        guard isTextbook, let core, let pack else { book = nil; showContents = true; return }
        let p = path
        Task { @MainActor in
            book = try? await core.library.textbookContents(packId: pack, path: p)
            if book != nil || !model.headings.isEmpty { showContents = true }
        }
    }

    /// Listen (Android's VoiceButton): start on this page, else pause or resume the voice reading it.
    @ViewBuilder var listenButton: some View {
        if readingThisPage, let voice {
            Button { voice.voice.player.playPause() } label: { Image(systemName: voice.ui.playing ? "pause.circle" : "headphones.circle") }
                .accessibilityLabel(voice.ui.playing ? "Pause" : "Resume")
                .accessibilityIdentifier("reader-listen")
        } else {
            Button { listen() } label: { Image(systemName: "headphones") }
                .accessibilityLabel("Listen")
                .accessibilityIdentifier("reader-listen")
        }
    }

    /// Starts the voice at the first block the page shows, or at the article's saved place when that is further on.
    func listen() {
        guard let voice else { return }
        following = true
        let (pack, p, t) = (packId, path, title)
        controller.evaluate(GrangerCoreEntry.shared.readFirstVisible()) { json in
            let ref = GrangerCoreEntry.shared.blockRef(json: json)
            voice.voice.readArticle(packId: pack, path: p, title: t, blockId: ref?.id, offset: ref.flatMap { $0.offset >= 0 ? KotlinInt(value: $0.offset) : nil })
        }
    }

    /// Read from here: the selection's sentence.
    func readFromHere() {
        guard let voice else { return }
        following = true
        let (pack, p, t) = (packId, path, title)
        controller.evaluate(GrangerCoreEntry.shared.readSelectionBlock()) { json in
            guard let ref = GrangerCoreEntry.shared.blockRef(json: json) else { return }
            voice.voice.readArticleFrom(packId: pack, path: p, title: t, blockId: ref.id, offset: ref.offset >= 0 ? KotlinInt(value: ref.offset) : nil)
        }
    }

    /// Marks the voice's sentence when it's on this page and Settings › Voice says to; clears it otherwise.
    func markSentence() {
        guard let voice, controller.ready else { return }
        guard voice.voice.prefs.markSentence.value.boolValue, let mark = voice.voice.articleMark(packId: packId, path: path) else {
            controller.evaluate(GrangerCoreEntry.shared.readClear())
            return
        }
        controller.evaluate(GrangerCoreEntry.shared.readMark(blockId: mark.blockId, prefix: mark.prefix, start: mark.start, end: mark.end, scroll: following))
    }

    /// Plan LB2: a pack page reopens where it was left (Android's reading_positions): the saved share of the page's height.
    func restorePlace() {
        guard let core, let pack else { return }
        let p = path
        Task { @MainActor in
            guard let fraction = try? await core.library.packPosition(packId: pack, path: p)?.floatValue, fraction > 0.01 else { return }
            controller.evaluate("(function(){var h=document.documentElement.scrollHeight-window.innerHeight;window.scrollTo(0,Math.max(0,h)*\(fraction));return ''})()")
            // The voice's sentence, where it's reading this page, over the saved place.
            if readingThisPage { markSentence() }
        }
    }

    /// How far down a pack page the reader is, saved as it's left.
    func savePlace() {
        guard let core, let pack, controller.ready else { return }
        let p = path
        controller.evaluate("(function(){var h=document.documentElement.scrollHeight-window.innerHeight;return String(h>0?window.scrollY/h:0)})()") { answer in
            guard let answer, let fraction = Float(answer) else { return }
            Task { try? await core.library.savePackPosition(packId: pack, path: p, fraction: min(max(fraction, 0), 1)) }
        }
    }

    static func isDocument(_ path: String) -> Bool {
        let p = path.lowercased().components(separatedBy: "?")[0]
        return p.hasSuffix(".pdf") || p.hasSuffix(".epub")
    }

    /// The document into the shelf and the reader, over the article, so Back returns to the page (Android's Plan P2).
    func openDocument(pack: String, path: String) {
        guard let core else { return }
        Task { problem = await PackDocumentOpener.open(core: core, pack: pack, path: path, linkText: "", openRoute: openRoute) }
    }
}
