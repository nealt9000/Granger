import CryptoKit
import GrangerCoreKit
import SQLite3
import WebKit
import XCTest
@testable import Granger

/// Plan I8 Task 1, Neal's Simulator findings, round 1: the pieces that hold each fix without a UI.
final class I8FindingsTests: XCTestCase {
    /// F5: a download is checked in the algorithm its record names: archive.org's sha1 and md5 as well as sha256.
    func testDownloadsCheckSha1AndMd5() throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("i8-hash-\(UUID().uuidString).bin")
        let bytes = Data((0..<(3 << 20)).map { UInt8(truncatingIfNeeded: $0 &* 31) })   // three 1 MB pieces
        try bytes.write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        func hex<D: Sequence>(_ d: D) -> String where D.Element == UInt8 { d.map { String(format: "%02x", $0) }.joined() }
        XCTAssertEqual(UrlSessionTransferKt.fileHash(path: file.path, algorithm: .sha256), hex(SHA256.hash(data: bytes)))
        XCTAssertEqual(UrlSessionTransferKt.fileHash(path: file.path, algorithm: .sha1), hex(Insecure.SHA1.hash(data: bytes)))
        XCTAssertEqual(UrlSessionTransferKt.fileHash(path: file.path, algorithm: .md5), hex(Insecure.MD5.hash(data: bytes)))
        XCTAssertNil(UrlSessionTransferKt.fileHash(path: file.path + ".gone", algorithm: .md5))
    }

    /// F6: a trail's step goes back to its place on the stack, or opens it there; Explore is the tab's start.
    func testTrailSteps() {
        let topic = Route.topic(lang: "en", path: "Jaws")
        let subject = Route.subject(id: "film")
        let room = Route.room(subject: "film", facet: "films")
        XCTAssertEqual(TrailPlace.path([subject, room, topic], to: .subject("film")), [subject])
        XCTAssertEqual(TrailPlace.path([subject, room, topic], to: .room(subject: "film", facet: "films")), [subject, room])
        XCTAssertEqual(TrailPlace.path([topic], to: .subject("film")), [topic, subject])
        XCTAssertEqual(TrailPlace.path([subject, room], to: .explore), [])
    }

    /// F8: a tab tapped in the tab bar shows its start, and only that tab's stack is emptied.
    func testTabTapClearsOnlyThatTab() {
        var home: [Route] = [.games], search: [Route] = [.archive], explore: [Route] = [.subject(id: "film")]
        var library: [Route] = [.collection(id: "c:books")], listen: [Route] = [.librivox]
        RootView.clear(.library, home: &home, search: &search, explore: &explore, library: &library, listen: &listen)
        XCTAssertEqual(library, [])
        XCTAssertEqual(home, [.games])
        XCTAssertEqual(explore, [.subject(id: "film")])
        RootView.clear(.explore, home: &home, search: &search, explore: &explore, library: &library, listen: &listen)
        XCTAssertEqual(explore, [])
    }

    /// F12: the language row names the language iOS stored for Granger, mapped to the two the app has words for.
    func testAppLanguageChoice() {
        XCTAssertEqual(AppLanguage.chosen(["es-US", "en-US"]), "es")
        XCTAssertEqual(AppLanguage.chosen(["es-MX"]), "es")
        XCTAssertEqual(AppLanguage.chosen(["en-GB", "es"]), "en")
        XCTAssertEqual(AppLanguage.chosen(["fr-FR", "es-ES"]), "es")
        XCTAssertEqual(AppLanguage.chosen([]), AppLanguage.code)
    }

    /// F7: in Night a page with dark text and no ground of its own (a Gutenberg book's HTML) gets a paper ground; a
    /// page with its own background or light text is left as it is; by day nothing changes.
    @MainActor
    func testNightPaperGround() async throws {
        let plain = "<html><body style='color:#000'><p>Chapter I</p></body></html>"
        let night = try await ground(plain, dark: true)
        XCTAssertEqual(night, "rgb(255, 255, 255)")
        let day = try await ground(plain, dark: false)
        XCTAssertEqual(day, "rgba(0, 0, 0, 0)")
        let own = try await ground("<html><body style='background:#123456;color:#000'><p>x</p></body></html>", dark: true)
        XCTAssertEqual(own, "rgba(0, 0, 0, 0)")
        let light = try await ground("<html><body style='color:#eee'><p>x</p></body></html>", dark: true)
        XCTAssertEqual(light, "rgba(0, 0, 0, 0)")
    }

    // MARK: - Round 2 (2026-11-30)

    /// G1: the reader's bars come back with a new page (another address, or a script's route such as a Gutenberg
    /// pack's `#/book/…`), not with a jump to a place in the same page.
    func testNewPageBringsTheBars() throws {
        func url(_ s: String) throws -> URL { try XCTUnwrap(URL(string: s)) }
        let page = try url("granger-zim://p/A/Moon")
        XCTAssertTrue(ArticleWebView.Coordinator.isNewPage(from: page, to: try url("granger-zim://p/A/Sun")))
        XCTAssertFalse(ArticleWebView.Coordinator.isNewPage(from: page, to: try url("granger-zim://p/A/Moon#cite_note-1")))
        XCTAssertFalse(ArticleWebView.Coordinator.isNewPage(from: page, to: page))
        XCTAssertTrue(ArticleWebView.Coordinator.isNewPage(from: try url("granger-zim://g/index.html#/"), to: try url("granger-zim://g/index.html#/book/123")))
        XCTAssertTrue(ArticleWebView.Coordinator.isNewPage(from: page, to: try url("granger-zim://p/A/Moon?x=1")))
    }

    /// G3: on a phone-width page a Wikipedia sidebar (Renaissance's, floated by its own template style at 22em) and a
    /// right-hand figure take the whole width, so the words beside them are never a sliver.
    @MainActor
    func testPhoneWidthFloatsTakeTheWidth() async throws {
        let css = GrangerCoreEntryAccess.onlineCss
        let html = """
        <html><head><meta name="viewport" content="width=device-width, initial-scale=1"><style>\(css)</style></head>
        <body class="mw-content-ltr mediawiki mw-parser-output parsoid-body"><section>
        <style>.mw-parser-output .sidebar{width:22em;float:right;clear:right;margin:0.5em 0 1em 1em;font-size:88%;display:table}
        @media(max-width:640px){body.mediawiki .mw-parser-output .sidebar{width:100%!important;float:none!important}}
        .mw-parser-output .quotebox{float:right;width:20em}</style>
        <table class="sidebar nomobile"><tbody><tr><th>Renaissance</th></tr><tr><td><div style="height:300px">Vitruvian Man</div></td></tr></tbody></table>
        <p id="beside">The Renaissance was a period of history and a European cultural movement covering the 15th and 16th centuries.</p>
        <figure class="mw-default-size mw-halign-right" typeof="mw:File/Thumb"><img width="250" height="340" style="background:#888"><figcaption>A picture</figcaption></figure>
        <p id="figure">Words after the figure, which should run the whole width of the page and not in a narrow column beside it.</p>
        <div class="quotebox">A quote</div><p id="quote">Words after the quote box run the whole width of the page too, line after line, never squeezed beside it.</p>
        <div style="float:right;width:200px;height:100px">A box</div><p id="box">And after a box floated by its own inline style, the words still run the whole width of the page, line after line.</p>
        </section></body></html>
        """
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        let window = UIWindow(frame: web.frame)
        window.addSubview(web)
        window.isHidden = false
        let loaded = Loaded()
        web.navigationDelegate = loaded
        web.loadHTMLString(html, baseURL: nil)
        try await loaded.wait()
        XCTAssertTrue(loaded.done, "the page loaded")
        let body = try await web.evaluateJavaScript("document.body.clientWidth") as? Double ?? 0
        XCTAssertGreaterThan(body, 300)
        for id in ["beside", "figure", "quote", "box"] {
            let width = try await web.evaluateJavaScript("document.getElementById('\(id)').getBoundingClientRect().width") as? Double ?? 0
            let lineBox = try await web.evaluateJavaScript(
                "(function(){var r=document.createRange();r.selectNodeContents(document.getElementById('\(id)'));var w=0;for(const b of r.getClientRects()){w=Math.max(w,b.width)};return w})()") as? Double ?? 0
            XCTAssertGreaterThan(lineBox, body * 0.8, "\(id): its lines run the page's width (\(lineBox) of \(body), box \(width))")
        }
    }

    /// The root element's computed background after [html] loads with the reader's scripts.
    @MainActor
    private func ground(_ html: String, dark: Bool) async throws -> String {
        let config = WKWebViewConfiguration()
        config.userContentController.addUserScript(WKUserScript(source: PageBridge.paperGround, injectionTime: .atDocumentEnd, forMainFrameOnly: true))
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 320, height: 480), configuration: config)
        web.isOpaque = false
        web.overrideUserInterfaceStyle = dark ? .dark : .light
        let window = UIWindow(frame: web.frame)
        window.addSubview(web)
        window.isHidden = false
        let loaded = Loaded()
        web.navigationDelegate = loaded
        web.loadHTMLString(html, baseURL: nil)
        try await loaded.wait()
        XCTAssertTrue(loaded.done, "the page loaded")
        let value = try await web.evaluateJavaScript("getComputedStyle(document.documentElement).backgroundColor")
        return value as? String ?? ""
    }

    // MARK: G8, paths stored under an older container

    private static let oldApp = "18117FA7-0000-4000-8000-00000000A001"
    private static let newApp = "5E88FA73-0000-4000-8000-00000000B002"
    private static let phone = "/private/var/mobile/Containers/Data/Application/"
    private static let sim = "/Users/someone/Library/Developer/CoreSimulator/Devices/99BD10EF-0000-4000-8000-00000000C003/data/Containers/Data/Application/"

    /// G8, the rule: a path into the app's own folders (Library, Documents/Packs, Books, .granger…) under an older
    /// container points at today's; today's own, a path outside any container, and another app's Documents are left.
    func testContainerPathRule() {
        let home = Self.phone + Self.newApp
        func rebase(_ s: String, _ h: String = home) -> String? { ContainerPaths.shared.rebase(stored: s, home: h) }
        let lib = "/Library/Application Support/granger/saved/abc"
        XCTAssertEqual(rebase(Self.phone + Self.oldApp + lib), home + lib)
        XCTAssertEqual(rebase("/var/mobile/Containers/Data/Application/" + Self.oldApp + "/Documents/Packs/k.zim"), home + "/Documents/Packs/k.zim")
        XCTAssertEqual(rebase(Self.phone + Self.oldApp + "/Documents/Books/nautilus/x.pdf"), home + "/Documents/Books/nautilus/x.pdf")
        XCTAssertEqual(rebase(Self.phone + Self.oldApp + "/Documents/.granger/voices/v.zip"), home + "/Documents/.granger/voices/v.zip")
        XCTAssertNil(rebase(home + "/Documents/Packs/k.zim"), "already today's")
        XCTAssertNil(rebase("/var/mobile/Containers/Data/Application/" + Self.newApp + "/Documents/Packs/k.zim"), "today's, without /private")
        XCTAssertNil(rebase("/Users/someone/Music/song.mp3"), "not in a container")
        XCTAssertNil(rebase("https://example.org/Containers/Data/Application/x"), "not a container path")
        XCTAssertNil(rebase(Self.phone + Self.oldApp + "/Documents/Inbox/song.mp3"), "another app's Documents")
        XCTAssertNil(rebase(Self.phone + Self.oldApp + lib, "/Users/someone/granger"), "home isn't a container")
        // A Simulator's container, a file:// URI and a path inside JSON.
        let simHome = Self.sim + Self.newApp
        XCTAssertEqual(rebase(Self.sim + Self.oldApp + "/Documents/Books/granger/a.epub", simHome), simHome + "/Documents/Books/granger/a.epub")
        XCTAssertEqual(rebase("file://" + Self.sim + Self.oldApp + "/Documents/.granger/media/01%20-%20Song.mp3", simHome),
                       "file://" + simHome + "/Documents/.granger/media/01%20-%20Song.mp3")
        XCTAssertEqual(rebase("{\"cover\":\"" + Self.phone + Self.oldApp + "/Library/a.jpg\",\"n\":1}"), "{\"cover\":\"" + home + "/Library/a.jpg\",\"n\":1}")
        // Both a Library path and a Documents path in one value.
        XCTAssertEqual(rebase(Self.phone + Self.oldApp + "/Library/x|" + Self.phone + Self.oldApp + "/Documents/Packs/y"), home + "/Library/x|" + home + "/Documents/Packs/y")
    }

    /// G8, at launch: both databases' stale paths (any table, any text column, Library and Documents) point at today's
    /// container; full-text tables and other apps' paths are left; the marker makes the next launch a file read.
    func testContainerPathsAtLaunch() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("g8-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let old = Self.phone + Self.oldApp, home = Self.phone + Self.newApp
        let library = dir.appendingPathComponent("library.db").path, downloads = dir.appendingPathComponent("downloads.db").path
        try Self.sql(library, """
            CREATE TABLE books (id TEXT NOT NULL PRIMARY KEY, filePath TEXT NOT NULL, coverPath TEXT, sizeBytes INTEGER NOT NULL);
            INSERT INTO books VALUES ('a', '\(old)/Library/Application Support/granger/saved/a', NULL, 1);
            INSERT INTO books VALUES ('b', '\(old)/Documents/Books/nautilus/b.pdf', '\(old)/Library/Application Support/granger/covers/b.jpg', 2);
            INSERT INTO books VALUES ('c', '\(home)/Documents/Books/granger/c.epub', NULL, 3);
            CREATE TABLE packs (id TEXT NOT NULL PRIMARY KEY, filePath TEXT NOT NULL);
            INSERT INTO packs VALUES ('p', '\(old)/Documents/Packs/k.zim');
            CREATE TABLE media_folders (uri TEXT NOT NULL PRIMARY KEY);
            INSERT INTO media_folders VALUES ('file://\(Self.phone)0A0A0A0A-0000-4000-8000-000000000000/Documents/Inbox/');
            CREATE VIRTUAL TABLE book_text USING fts4(body);
            INSERT INTO book_text VALUES ('words about \(old)/Library/x');
            """)
        try Self.sql(downloads, """
            CREATE TABLE downloads (itemId TEXT NOT NULL PRIMARY KEY, filePath TEXT NOT NULL, kind TEXT NOT NULL);
            INSERT INTO downloads VALUES ('v', '\(old)/Documents/.granger/voices/v.zip', 'VOICE');
            INSERT INTO downloads VALUES ('m', '\(old)/Documents/models/e.litertlm', 'MODEL');
            """)
        XCTAssertEqual(ContainerPaths.shared.atLaunch(dir: dir.path, home: home), 6)
        XCTAssertEqual(try Self.column(library, "SELECT filePath FROM books ORDER BY id"),
                       ["\(home)/Library/Application Support/granger/saved/a", "\(home)/Documents/Books/nautilus/b.pdf", "\(home)/Documents/Books/granger/c.epub"])
        XCTAssertEqual(try Self.column(library, "SELECT coverPath FROM books WHERE id = 'b'"), ["\(home)/Library/Application Support/granger/covers/b.jpg"])
        XCTAssertEqual(try Self.column(library, "SELECT filePath FROM packs"), ["\(home)/Documents/Packs/k.zim"])
        XCTAssertEqual(try Self.column(library, "SELECT uri FROM media_folders"), ["file://\(Self.phone)0A0A0A0A-0000-4000-8000-000000000000/Documents/Inbox/"])
        XCTAssertEqual(try Self.column(library, "SELECT body FROM book_text"), ["words about \(old)/Library/x"])
        XCTAssertEqual(try Self.column(downloads, "SELECT filePath FROM downloads ORDER BY itemId"),
                       ["\(home)/Documents/models/e.litertlm", "\(home)/Documents/.granger/voices/v.zip"])
        let marker = try String(contentsOf: dir.appendingPathComponent(ContainerPaths.shared.MARKER), encoding: .utf8)
        XCTAssertEqual(marker, home)
        // The next launch in the same container reads the marker and stops.
        try Self.sql(library, "UPDATE packs SET filePath = '\(old)/Documents/Packs/k.zim'")
        XCTAssertEqual(ContainerPaths.shared.atLaunch(dir: dir.path, home: home), 0)
        // Moved again: looked through again.
        let newer = Self.phone + "77777777-0000-4000-8000-00000000D004"
        XCTAssertEqual(ContainerPaths.shared.atLaunch(dir: dir.path, home: newer), 7)
        XCTAssertEqual(try Self.column(library, "SELECT filePath FROM packs"), ["\(newer)/Documents/Packs/k.zim"])
        // A fresh install: no databases, nothing made, the marker written.
        let fresh = dir.appendingPathComponent("fresh", isDirectory: true)
        try FileManager.default.createDirectory(at: fresh, withIntermediateDirectories: true)
        XCTAssertEqual(ContainerPaths.shared.atLaunch(dir: fresh.path, home: home), 0)
        XCTAssertFalse(FileManager.default.fileExists(atPath: fresh.appendingPathComponent("library.db").path))
    }

    /// G8, in the app: a book and a pack whose rows name an older container (as after an update) open again once the
    /// paths are rewritten, the pack without a refresh and the book without being copied out again.
    func testBookAndPackOpenAfterTheContainerMoves() async throws {
        let env = ProcessInfo.processInfo.environment
        guard let pdf = env["GRANGER_TEST_PDF"], !pdf.isEmpty else { throw XCTSkip("no GRANGER_TEST_PDF") }
        guard let zim = env["GRANGER_TEST_ZIM"], !zim.isEmpty else { throw XCTSkip("no GRANGER_TEST_ZIM") }
        let core = try XCTUnwrap(Core.shared, "the host app's core")
        let current = (NSHomeDirectory() as NSString).lastPathComponent
        func older(_ p: String) -> String { p.replacingOccurrences(of: current, with: "00000000-0000-4000-8000-0000000000E5") }
        XCTAssertNotEqual(older(core.folder.path), core.folder.path, "the host runs in a container")

        let to = core.packsFolder.appendingPathComponent("g8-test.zim")
        if !FileManager.default.fileExists(atPath: to.path) { try FileManager.default.copyItem(atPath: zim, toPath: to.path) }
        defer { try? FileManager.default.removeItem(at: to) }
        try await core.library.refreshPacks()
        let packs = try await core.library.packs.first(where: { _ in true }) ?? []
        let pack = try XCTUnwrap(packs.first { $0.filePath == to.path && $0.status == .ok }, "the test pack listed")

        let result = try await core.library.importBook(path: pdf, displayName: "field-notes.pdf")
        let id: String
        switch onEnum(of: result) {
        case let .imported(r): id = r.bookId
        case let .alreadyThere(r): id = r.bookId
        default: return XCTFail("not imported: \(result)")
        }
        let stored = try await core.library.book(id: id)
        let real = try XCTUnwrap(stored).filePath

        // The rows as an older container left them; the pack's open handle closed, as after a relaunch.
        try Self.sql(core.folder.appendingPathComponent("library.db").path,
                     "UPDATE packs SET filePath = '\(older(to.path))' WHERE id = '\(pack.id)'")
        try await core.library.setStoredPath(bookId: id, path: older(real))
        try await core.library.packLibrary.fileReplaced(path: older(to.path))
        XCTAssertNil(core.library.packLibrary.archive(packId: pack.id), "the stale path doesn't open")

        XCTAssertGreaterThanOrEqual(core.library.rebaseContainerPaths(home: NSHomeDirectory()), 2)
        XCTAssertNotNil(core.library.packLibrary.archive(packId: pack.id), "the pack opens at today's path")
        let rows = try await core.library.packs.first(where: { _ in true }) ?? []
        XCTAssertEqual(rows.first { $0.id == pack.id }?.filePath, to.path)
        let after = try await core.library.book(id: id)
        XCTAssertEqual(after?.filePath, real)
        let opened = try await core.library.openableBook(id: id)
        XCTAssertEqual(opened?.filePath, real)
        // And read straight from a stale row (the launch rewrite not yet run), the book still opens.
        try await core.library.setStoredPath(bookId: id, path: older(real))
        let reopened = try await core.library.openableBook(id: id)
        XCTAssertEqual(reopened?.filePath, real)
    }

    private static func sql(_ file: String, _ statements: String) throws {
        var db: OpaquePointer?
        guard sqlite3_open(file, &db) == SQLITE_OK else { throw NSError(domain: "sqlite", code: 1) }
        defer { sqlite3_close(db) }
        sqlite3_busy_timeout(db, 5000)
        var error: UnsafeMutablePointer<CChar>?
        if sqlite3_exec(db, statements, nil, nil, &error) != SQLITE_OK {
            let why = error.map { String(cString: $0) } ?? "?"
            sqlite3_free(error)
            throw NSError(domain: "sqlite", code: 2, userInfo: [NSLocalizedDescriptionKey: why])
        }
    }

    private static func column(_ file: String, _ query: String) throws -> [String] {
        var db: OpaquePointer?
        guard sqlite3_open_v2(file, &db, SQLITE_OPEN_READONLY, nil) == SQLITE_OK else { throw NSError(domain: "sqlite", code: 1) }
        defer { sqlite3_close(db) }
        var st: OpaquePointer?
        guard sqlite3_prepare_v2(db, query, -1, &st, nil) == SQLITE_OK else { throw NSError(domain: "sqlite", code: 3) }
        defer { sqlite3_finalize(st) }
        var out: [String] = []
        while sqlite3_step(st) == SQLITE_ROW { out.append(sqlite3_column_text(st, 0).map { String(cString: $0) } ?? "") }
        return out
    }

    // MARK: G10, G11, an online article's colours and width

    /// A page source that serves one prepared page.
    private final class OnePage: PageSource {
        let html: Data
        init(_ html: String) { self.html = Data(html.utf8) }
        func item(pack: String, path: String) -> (data: Data, mimeType: String)? {
            path == "Moon" ? (html, "text/html; charset=utf-8") : nil
        }
    }

    /// G10, G11: an online article, prepared as the source prepares it and served through the reader's scheme, has
    /// Granger's Field paper and ink by day and Night's at night, and nothing in it runs wider than the phone (a wide
    /// timeline picture, a navbox, a wide table). The stylesheet arrives inside the page.
    @MainActor
    func testOnlineArticleHasTheReadersColoursAndThePhonesWidth() async throws {
        let parsoid = """
        <html><head><title>Moon</title><link rel="stylesheet" href="/w/load.php?modules=skin"></head>
        <body class="mw-content-ltr mediawiki mw-parser-output parsoid-body"><section>
        <p id="words">The Moon is Earth's only natural satellite.</p>
        <div class="timeline-wrapper"><img width="1000" height="40" style="background:#888"></div>
        <table class="wikitable"><tr><td style="white-space:nowrap">A wide table cell that runs on and on and on and on, far past the edge of any phone held upright</td></tr></table>
        <div class="navbox"><table style="width:774px"><tr><th>Moon navigation</th></tr></table></div>
        </section></body></html>
        """
        let page = GrangerCoreEntry.shared.transformOnline(html: parsoid, title: "Moon")
        XCTAssertTrue(page.contains("_granger/online.css"), "the prepared page links the stylesheet")
        let served = GrangerCoreEntryAccess.inlineStylesheet(Data(page.utf8))
        XCTAssertFalse(String(data: served, encoding: .utf8)!.contains("_granger/online.css"), "served with the stylesheet inside")
        for (dark, paper, ink) in [(false, "rgb(243, 238, 228)", "rgb(31, 24, 19)"), (true, "rgb(18, 33, 30)", "rgb(239, 228, 208)")] {
            let config = WKWebViewConfiguration()
            config.setURLSchemeHandler(ZimSchemeHandler(source: OnePage(page), appFiles: [:]), forURLScheme: ZimSchemeHandler.scheme)
            let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 393, height: 852), configuration: config)
            web.overrideUserInterfaceStyle = dark ? .dark : .light
            let window = UIWindow(frame: web.frame)
            window.overrideUserInterfaceStyle = dark ? .dark : .light
            window.addSubview(web)
            window.isHidden = false
            let loaded = Loaded()
            web.navigationDelegate = loaded
            web.load(URLRequest(url: URL(string: GrangerCoreBridge.url(pack: "wikipedia_en_online", path: "Moon"))!))
            try await loaded.wait()
            XCTAssertTrue(loaded.done, "the page loaded")
            let ground = try await web.evaluateJavaScript("getComputedStyle(document.body).backgroundColor") as? String
            let color = try await web.evaluateJavaScript("getComputedStyle(document.getElementById('words')).color") as? String
            XCTAssertEqual(ground, paper, dark ? "Night's paper" : "Field's paper")
            XCTAssertEqual(color, ink, dark ? "Night's ink" : "Field's ink")
            let wide = try await web.evaluateJavaScript("document.documentElement.scrollWidth") as? Double ?? 0
            let width = try await web.evaluateJavaScript("document.documentElement.clientWidth") as? Double ?? 0
            XCTAssertLessThanOrEqual(wide, width, "nothing runs wider than the phone")
        }
    }

    // MARK: - Round 4 (2026-12-02)

    /// A page source over a real pack (CoreKiwix through the shared ZimArchive).
    private final class PackPages: PageSource {
        let archive: ZimArchive
        init(_ archive: ZimArchive) { self.archive = archive }
        func item(pack: String, path: String) -> (data: Data, mimeType: String)? {
            guard let item = archive.read(path: path) else { return nil }
            return (GrangerCoreEntry.shared.bytes(of: item.bytes), item.mimeType)
        }
    }

    /// One page of [source] through the reader's scheme in a 393-wide WKWebView, by day or in Night.
    @MainActor
    private func served(_ source: PageSource, path: String, dark: Bool, ownLook: Bool) async throws -> (web: WKWebView, window: UIWindow) {
        let config = WKWebViewConfiguration()
        config.setURLSchemeHandler(ZimSchemeHandler(source: source, appFiles: [:], ownLook: ownLook), forURLScheme: ZimSchemeHandler.scheme)
        let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 393, height: 852), configuration: config)
        web.overrideUserInterfaceStyle = dark ? .dark : .light
        let window = UIWindow(frame: web.frame)
        window.overrideUserInterfaceStyle = dark ? .dark : .light
        window.addSubview(web)
        window.isHidden = false
        let loaded = Loaded()
        web.navigationDelegate = loaded
        web.load(URLRequest(url: URL(string: GrangerCoreBridge.url(pack: "wikipedia_en_ray-charles_mini", path: path))!))
        try await loaded.wait()
        XCTAssertTrue(loaded.done, "the page loaded")
        return (web, window)
    }

    /// G15: a kept Wikipedia pack page (a real mwoffliner Vector 2022 page, Ray Charles from Kiwix's sample pack) has
    /// the reader's Field paper and ink by day and Night's at night, where it had Wikipedia's own white (and Wikipedia's
    /// own night). With "Wikipedia's own look" on it keeps Wikipedia's colours. Either way no picture is reversed
    /// (Wikipedia's own night inverts those it marks), and nothing runs wider than the phone. The pack's main page,
    /// drawn by Kiwix with a look of its own, is served as it was.
    @MainActor
    func testKeptWikiPageFollowsTheReadersTheme() async throws {
        guard let path = ProcessInfo.processInfo.environment["GRANGER_TEST_WIKIPEDIA"], !path.isEmpty else { throw XCTSkip("no GRANGER_TEST_WIKIPEDIA") }
        let archive = try KiwixArchive.open(path).get()
        let source = PackPages(archive)
        let cases: [(dark: Bool, own: Bool, paper: String, ink: String)] = [
            (false, false, "rgb(243, 238, 228)", "rgb(31, 24, 19)"),
            (true, false, "rgb(18, 33, 30)", "rgb(239, 228, 208)"),
            (false, true, "rgb(248, 249, 250)", "rgb(32, 33, 34)"),
            (true, true, "rgb(32, 33, 34)", "rgb(234, 236, 240)"),
        ]
        let reversed = """
        (function () { var n = 0; document.querySelectorAll('img, .skin-invert').forEach(function (e) {
          for (var p = e; p; p = p.parentElement) { if (getComputedStyle(p).filter.indexOf('invert') >= 0) { n++; break; } } });
          return n; })()
        """
        for c in cases {
            let what = "\(c.dark ? "Night" : "Field")\(c.own ? ", own look" : "")"
            let (web, window) = try await served(source, path: "Ray_Charles", dark: c.dark, ownLook: c.own)
            defer { window.isHidden = true }
            let ground = try await web.evaluateJavaScript("getComputedStyle(document.body).backgroundColor") as? String
            let ink = try await web.evaluateJavaScript("getComputedStyle(document.querySelector('.mw-parser-output p:not(.mw-empty-elt)')).color") as? String
            XCTAssertEqual(ground, c.paper, "paper: \(what)")
            XCTAssertEqual(ink, c.ink, "ink: \(what)")
            let styled = try await web.evaluateJavaScript("!!document.getElementById('granger-wiki-css')") as? Bool
            XCTAssertEqual(styled, true, "the page's fit is in either look: \(what)")
            let marked = try await web.evaluateJavaScript("document.querySelectorAll('.skin-invert, .skin-invert-image').length") as? Int ?? 0
            XCTAssertGreaterThan(marked, 0, "the page has pictures Wikipedia's night would reverse")
            let flipped = try await web.evaluateJavaScript(reversed) as? Int ?? -1
            XCTAssertEqual(flipped, 0, "no picture reversed: \(what)")
            let wide = try await web.evaluateJavaScript("document.documentElement.scrollWidth") as? Double ?? 0
            let width = try await web.evaluateJavaScript("document.documentElement.clientWidth") as? Double ?? 0
            XCTAssertLessThanOrEqual(wide, width, "nothing runs wider than the phone: \(what)")
        }
        // The pack's main page (Kiwix's own gallery) and any page with a look of its own come through as they were.
        let main = try XCTUnwrap(archive.mainPath)
        let mainBytes = try XCTUnwrap(source.item(pack: "p", path: main)).data
        XCTAssertEqual(GrangerCoreEntryAccess.prepare(mainBytes, ownLook: false), mainBytes)
        let question = Data("<html><head></head><body class=\"question-page\"><p>Q</p></body></html>".utf8)
        XCTAssertEqual(GrangerCoreEntryAccess.prepare(question, ownLook: false), question)
        archive.close()
    }

    private final class Loaded: NSObject, WKNavigationDelegate {
        var done = false
        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { done = true }
        /// Until the page has loaded, or 30 s: GitHub's Mac can take over 5 s to load even a one-line page.
        @MainActor
        func wait() async throws {
            for _ in 0..<600 where !done { try await Task.sleep(for: .milliseconds(50)) }
        }
    }
}
