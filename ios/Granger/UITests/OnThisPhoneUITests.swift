import CryptoKit
import XCTest

/// Plan LB2: Library's two sides. A test catalog (`-debugCatalog`, unsigned) lists the test pack (based.cooking) on Food,
/// water & survival; `-debugPack` puts it on the phone and `-debugPackPage` reads one of its pages. No network.
final class OnThisPhoneUITests: XCTestCase {
    /// Plan LB3 round 3: the next run (the unit tests' host is this app) doesn't inherit this class's data.
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private static let packId = "66400cc6-9505-f370-89ac-7a801f583cd8"

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"] else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    private func env(_ key: String) throws -> String {
        guard let v = ProcessInfo.processInfo.environment[key], !v.isEmpty else { throw XCTSkip("no \(key): run through tools/ios/test.sh") }
        return v
    }

    private func catalog() throws -> String {
        let zero = String(repeating: "0", count: 64)
        let json = """
        {"formatVersion": 1, "generatedAt": "2026-12-04T00:00:00Z", "packs": [
          {"id": "based_cooking", "title": "Based Cooking", "description": "Recipes", "category": "test", "language": "eng",
           "sizeBytes": 15774733, "sha256": "\(zero)", "urls": ["https://download.kiwix.org/zim/other/based.cooking_en_all_2026-11.zim"],
           "snapshotDate": "2026-11-01", "license": "CC0", "hasFulltextIndex": true, "zimUuid": "\(Self.packId)",
           "zimName": "based.cooking_en_all", "domain": "food"},
          {"id": "lbtest_medicine", "title": "Test Medical Encyclopedia", "description": "A test", "category": "test", "language": "eng",
           "sizeBytes": 2000000000, "sha256": "\(zero)", "urls": ["https://download.kiwix.org/zim/other/lbtest_medicine_2026-11.zim"],
           "snapshotDate": "2026-11-01", "license": "CC0", "hasFulltextIndex": true, "zimUuid": "u-lbtest_medicine",
           "zimName": "lbtest_medicine", "domain": "medicine"}
        ]}
        """
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("lb2-catalog-\(UUID().uuidString.prefix(6)).json")
        try json.write(to: file, atomically: true, encoding: .utf8)
        return file.path
    }

    private func launch(_ extra: [String]) throws -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugCatalog", try catalog()] + extra
        app.launch()
        return app
    }

    private func library(_ app: XCUIApplication) {
        let tab = app.tabBars.buttons["Library"]
        XCTAssertTrue(tab.waitForExistence(timeout: 20), "the Library tab")
        tab.tap()
        for _ in 0..<5 where !app.navigationBars["Library"].waitForExistence(timeout: 2) {
            let back = app.navigationBars.buttons.element(boundBy: 0)
            if back.exists { back.tap() }
        }
    }

    /// With nothing kept, Library opens on Get more (call 1): the shelves, then Everything by kind; On this phone says
    /// nothing is kept yet.
    func testNothingKeptOpensOnGetMore() throws {
        let app = try launch([])
        library(app)
        XCTAssertTrue(app.buttons["lb-tile-medicine"].waitForExistence(timeout: 30), "Get more's shelves")
        let everything = app.buttons["everything-by-kind"]
        XCTAssertTrue(app.reveal(everything), "Everything by kind")
        everything.tap()
        XCTAssertTrue(app.buttons["getmore-books"].waitForExistence(timeout: 10), "today's Get more screen")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.buttons["On this phone"].firstMatch.tap()
        XCTAssertTrue(app.descendants(matching: .any)["nothing-kept"].waitForExistence(timeout: 10), "nothing kept yet")
        shot(app, "lb2-nothing-kept")
    }

    /// A pack page read in the reader is recorded (positions and History): Library opens on On this phone with the page
    /// under Continue and the pack on its shelf, "Reading: …" there; Get more's tile says "1 here"; Home's Continue has
    /// the page with the pack's name.
    func testAPackPageCountsOnThisPhoneAndInContinue() throws {
        let zim = try env("GRANGER_TEST_ZIM")
        let app = try launch(["-debugPack", zim, "-debugPackPage", "based.cooking/tabouleh/"])
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 30), "the page in the reader")
        XCTAssertTrue(app.navigationBars.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Tabouleh'")).firstMatch.waitForExistence(timeout: 15),
                      "the page's title")
        sleep(2)
        library(app)
        let page = app.buttons["continue-page-\(Self.packId)"]
        XCTAssertTrue(page.waitForExistence(timeout: 20), "the pack page under Continue")
        XCTAssertTrue(page.label.contains("Tabouleh"), page.label)
        let tile = app.buttons["phone-tile-food"]
        XCTAssertTrue(app.reveal(tile), "Food, water & survival under By shelf")
        XCTAssertTrue(tile.label.contains("1 pack"), tile.label)
        XCTAssertTrue(tile.label.contains("MB"), tile.label)
        XCTAssertFalse(app.buttons["phone-tile-medicine"].exists, "only shelves with something kept")
        shot(app, "lb2-on-this-phone")
        tile.tap()
        let pack = app.buttons["phone-pack-\(Self.packId)"]
        XCTAssertTrue(pack.waitForExistence(timeout: 15), "the pack on its shelf")
        XCTAssertTrue(pack.label.contains("Reading: Tabouleh"), pack.label)
        shot(app, "lb2-phone-shelf")
        let more = app.buttons["more-on-shelf"]
        XCTAssertTrue(app.reveal(more), "More on this shelf")
        more.tap()
        XCTAssertTrue(app.descendants(matching: .any)["lb-shelf-head"].waitForExistence(timeout: 15), "the shelf's Get more screen")

        library(app)
        app.buttons["Get more"].firstMatch.tap()
        let food = app.buttons["lb-tile-food"]
        XCTAssertTrue(food.waitForExistence(timeout: 20), "Get more's Food tile")
        XCTAssertTrue(food.label.contains("1 here"), food.label)

        // The page was opened on Home's stack: back to Home's top.
        app.tabBars.buttons["Home"].tap()
        for _ in 0..<5 where !app.navigationBars["Granger"].waitForExistence(timeout: 2) {
            let back = app.navigationBars.buttons.element(boundBy: 0)
            if back.exists { back.tap() }
        }
        let home = app.buttons["continue-page-\(Self.packId)"]
        XCTAssertTrue(app.reveal(home), "Home's Continue has the pack page")
        XCTAssertTrue(home.label.contains("based.cooking"), home.label)
        home.tap()
        XCTAssertTrue(app.navigationBars.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Tabouleh'")).firstMatch.waitForExistence(timeout: 15),
                      "it reopens at the page")
    }
}

/// Plan LB3: a LibreTexts pack as a shelf of textbooks. The fixture (testdata/libretexts, `-debugPack` with its `.gbooks`
/// beside it) holds Algebra (8 pages), Economics and a nested photography book. No network.
final class LibreTextsUITests: XCTestCase {
    /// Plan LB3 round 3: the next run (the unit tests' host is this app) doesn't inherit this class's data.
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private static let algebra = "book:kiwix:libretexts.org_en_test/Bookshelves/Mathematics/Algebra"

    private func title(_ app: XCUIApplication, _ words: String) -> Bool {
        app.navigationBars.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch.waitForExistence(timeout: 20)
    }

    /// A textbook's contents, its pages in the reader with Next, and its place: the contents say where to continue and
    /// how much is read, and Library's Continue has the book.
    func testATextbookReadsInTheReaderWithItsContentsAndPlace() throws {
        guard let zim = ProcessInfo.processInfo.environment["GRANGER_TEST_LIBRETEXTS"], !zim.isEmpty else {
            throw XCTSkip("no GRANGER_TEST_LIBRETEXTS: run through tools/ios/test.sh")
        }
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugPack", zim, "-debugPackPage", "index/book_13"]
        app.launch()
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.waitForExistence(timeout: 30), "the contents in the reader")
        XCTAssertTrue(web.staticTexts["0 of 8 pages read"].waitForExistence(timeout: 20), "how much is read")
        XCTAssertTrue(web.links["2: Equations"].exists, "a chapter in the contents")
        web.links["Start reading"].tap()
        XCTAssertTrue(title(app, "1: Real Numbers"), "the first page, from the pack's clean HTML")
        let next = web.links.matching(NSPredicate(format: "label CONTAINS 'Next'")).firstMatch
        XCTAssertTrue(next.waitForExistence(timeout: 10), "Next at the page's foot")
        next.tap()
        XCTAssertTrue(title(app, "1.1: Integers"), "the next page in the book's order")
        sleep(1)
        let contents = web.links.matching(NSPredicate(format: "label CONTAINS 'Contents'")).firstMatch
        XCTAssertTrue(contents.waitForExistence(timeout: 10), "the book's line at the top")
        contents.tap()
        XCTAssertTrue(web.staticTexts["1 of 8 pages read"].waitForExistence(timeout: 20), "the page left by Next is read")
        XCTAssertTrue(web.links["Continue · 1.1: Integers"].exists, "Continue at the place")

        let tab = app.tabBars.buttons["Library"]
        XCTAssertTrue(tab.waitForExistence(timeout: 20), "the Library tab")
        tab.tap()
        for _ in 0..<5 where !app.navigationBars["Library"].waitForExistence(timeout: 2) {
            let back = app.navigationBars.buttons.element(boundBy: 0)
            if back.exists { back.tap() }
        }
        app.buttons["On this phone"].firstMatch.tap()
        let book = app.buttons["reading-\(Self.algebra)"]
        XCTAssertTrue(book.waitForExistence(timeout: 20), "the textbook under Continue, as a book")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'continue-page-'")).firstMatch.exists,
                       "not as loose pack pages")
        book.tap()
        XCTAssertTrue(app.webViews.firstMatch.staticTexts["1 of 8 pages read"].waitForExistence(timeout: 20), "it opens at its contents")
    }

    /// Every row of a textbook's contents opens its page in the reader, a tap beside its words as well as on them: a
    /// section, then a chapter (Plan LB3 round 1: a tap on the empty part of a row did nothing).
    func testARowInTheContentsOpensItsPage() throws {
        guard let zim = ProcessInfo.processInfo.environment["GRANGER_TEST_LIBRETEXTS"], !zim.isEmpty else {
            throw XCTSkip("no GRANGER_TEST_LIBRETEXTS: run through tools/ios/test.sh")
        }
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugPack", zim, "-debugPackPage", "index/book_13"]
        app.launch()
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.waitForExistence(timeout: 30), "the contents in the reader")
        let section = web.links["1.1: Integers"]
        XCTAssertTrue(section.waitForExistence(timeout: 20), "a section in the contents")
        // Beside the short title, near the row's right end, where the reader's own taps don't reach.
        web.coordinate(withNormalizedOffset: .zero)
            .withOffset(CGVector(dx: web.frame.width * 0.85, dy: section.frame.midY - web.frame.minY)).tap()
        XCTAssertTrue(title(app, "1.1: Integers"), "the section's page")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let chapter = app.webViews.firstMatch.links["2: Equations"]
        XCTAssertTrue(chapter.waitForExistence(timeout: 20), "back at the contents")
        chapter.tap()
        XCTAssertTrue(title(app, "2: Equations"), "the chapter's page")
        // The pack's own site opens in the reader too (not at a topic page), with its Listen and text size.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let site = app.webViews.firstMatch.links["Open the pack's own site"]
        XCTAssertTrue(site.waitForExistence(timeout: 20), "the own-site link")
        site.tap()
        XCTAssertTrue(title(app, "Test LibreTexts"), "the pack's site")
        XCTAssertTrue(app.buttons["Text settings"].exists, "in the reader")
    }

    /// The reader's Contents on a textbook page lists the book (Plan LB3 round 2, Neal's Pixel: it showed nothing, or
    /// only the page open): chapters and sections, the read page ticked, the page open marked; a tap opens that page.
    func testTheReadersContentsListTheBook() throws {
        guard let zim = ProcessInfo.processInfo.environment["GRANGER_TEST_LIBRETEXTS"], !zim.isEmpty else {
            throw XCTSkip("no GRANGER_TEST_LIBRETEXTS: run through tools/ios/test.sh")
        }
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugPack", zim, "-debugPackPage", "index/book_13"]
        app.launch()
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.links["Start reading"].waitForExistence(timeout: 30), "the contents in the reader")
        web.links["Start reading"].tap()
        XCTAssertTrue(title(app, "1: Real Numbers"), "the first page")
        let next = web.links.matching(NSPredicate(format: "label CONTAINS 'Next'")).firstMatch
        XCTAssertTrue(next.waitForExistence(timeout: 10), "Next at the page's foot")
        next.tap()
        XCTAssertTrue(title(app, "1.1: Integers"), "the next page")
        sleep(1)
        let button = app.buttons["reader-contents"].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 10) && button.isEnabled, "the reader's Contents")
        button.tap()
        let here = app.buttons["textbook-row-14"]
        XCTAssertTrue(here.waitForExistence(timeout: 20), "the book's sections in the sheet")
        XCTAssertEqual(here.value as? String, "Current page", "the page open is marked")
        XCTAssertEqual(app.buttons["textbook-row-13"].value as? String, "Already read", "the page left by Next is ticked")
        XCTAssertTrue(app.staticTexts["1 of 8 pages read"].exists, "how much is read")
        XCTAssertTrue(app.buttons["textbook-row-20"].exists || app.buttons["textbook-row-17"].exists, "the rest of the book")
        let chapter = app.buttons["textbook-row-17"]
        XCTAssertTrue(chapter.waitForExistence(timeout: 5), "a later chapter")
        chapter.tap()
        XCTAssertTrue(title(app, "2: Equations"), "a tap opens that page in the reader")
        XCTAssertFalse(app.otherElements["textbook-contents"].exists, "and closes the sheet")
    }

    /// In Spanish, a textbook's own words are Spanish: its contents and its pages' foot (Plan LB3 round 1).
    func testATextbookSpeaksTheAppLanguage() throws {
        guard let zim = ProcessInfo.processInfo.environment["GRANGER_TEST_LIBRETEXTS"], !zim.isEmpty else {
            throw XCTSkip("no GRANGER_TEST_LIBRETEXTS: run through tools/ios/test.sh")
        }
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-AppleLanguages", "(es)", "-AppleLocale", "es_419", "-onboarding.done", "YES", "-privacySeen", "YES",
                                                "-localOnly", "YES", "-wikiLanguage", "en", "-debugPack", zim, "-debugPackPage", "index/book_13"]
        app.launch()
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.staticTexts["0 de 8 páginas leídas"].waitForExistence(timeout: 30), "how much is read, in Spanish")
        web.links["Empezar a leer"].tap()
        XCTAssertTrue(title(app, "1: Real Numbers"), "the first page")
        let next = web.links.matching(NSPredicate(format: "label CONTAINS 'Siguiente'")).firstMatch
        XCTAssertTrue(next.waitForExistence(timeout: 10), "Siguiente at the page's foot")
        XCTAssertTrue(web.links.matching(NSPredicate(format: "label CONTAINS 'Índice'")).firstMatch.exists, "the book's line, in Spanish")
        // The reader's Contents (round 2), in Spanish too.
        app.buttons["reader-contents"].firstMatch.tap()
        let here = app.buttons["textbook-row-13"]
        XCTAssertTrue(here.waitForExistence(timeout: 20), "the book in the reader's Contents")
        XCTAssertEqual(here.value as? String, "Página actual", "the page open, in Spanish")
        XCTAssertTrue(app.staticTexts["0 de 8 páginas leídas"].exists, "how much is read, in Spanish")
    }

    // ---- Plan LB3 round 3: a LibreTexts pack's collection before the pack is kept (Neal: Statistics dead-ended).

    /// A test catalog naming the fixture pack on Science with its textbook list; the list is read from [listDir]'s copy
    /// (`-debugListDir`) when given, else it can't be had (Local only).
    private func launchCollection(_ zim: String, listFromFixture: Bool) throws -> XCUIApplication {
        let dir = (zim as NSString).deletingLastPathComponent
        let list = try Data(contentsOf: URL(fileURLWithPath: dir + "/libretexts-test.gbooks"))
        let listSha = SHA256.hash(data: list).map { String(format: "%02x", $0) }.joined()
        let json = """
        {"formatVersion": 1, "generatedAt": "2026-12-10T00:00:00Z", "packs": [
          {"id": "libretexts.org_en_test", "title": "Test LibreTexts", "description": "Test courses and bookshelves", "category": "Science & Math",
           "language": "en", "sizeBytes": 215779148, "sha256": "9a985b40452459664258b254f2b1225861c04266770d41b784236603c6fcdb86",
           "urls": ["https://download.kiwix.org/zim/libretexts/libretexts.org_en_test_2026-01.zim"], "snapshotDate": "2026-01-16",
           "license": "CC BY-NC-SA", "hasFulltextIndex": false, "zimUuid": "f6c49019-26e1-822c-ef82-42f8591299d6", "zimName": "libretexts.org_en_test",
           "domain": "science", "featured": false,
           "sidecars": [{"kind": "gbooks", "url": "https://example.invalid/libretexts-test.gbooks", "sha256": "\(listSha)", "sizeBytes": \(list.count), "schemaVersion": 2}]}
        ]}
        """
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("lt-catalog-\(UUID().uuidString.prefix(6)).json")
        try json.write(to: file, atomically: true, encoding: .utf8)
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugCatalog", file.path] + (listFromFixture ? ["-debugListDir", dir] : [])
        app.launch()
        let tab = app.tabBars.buttons["Library"]
        XCTAssertTrue(tab.waitForExistence(timeout: 20), "the Library tab")
        tab.tap()
        let science = app.buttons["lb-tile-science"]
        for _ in 0..<6 where !(science.exists && science.isHittable) { app.swipeUp() }
        XCTAssertTrue(science.waitForExistence(timeout: 20), "the Science shelf")
        science.tap()
        let pack = app.buttons["lb-pack-libretexts.org_en_test"]
        XCTAssertTrue(pack.waitForExistence(timeout: 20), "the LibreTexts pack on its shelf")
        XCTAssertTrue(pack.label.contains("Browse"), pack.label)
        pack.tap()
        return app
    }

    private func keepAsked(_ app: XCUIApplication) -> Bool {
        let alert = app.alerts.firstMatch
        guard alert.waitForExistence(timeout: 10), alert.buttons["Keep"].exists else { return false }
        alert.buttons["Cancel"].tap()
        return true
    }

    /// The pack's textbooks by section, each with its page count and that keeping the pack is how to read it; a tap on
    /// one asks to keep the pack (reading before keeping isn't built), and Keep the whole collection says its size.
    func testAPacksCollectionBeforeItsKeptListsItsTextbooksAndOffersKeep() throws {
        guard let zim = ProcessInfo.processInfo.environment["GRANGER_TEST_LIBRETEXTS"], !zim.isEmpty else {
            throw XCTSkip("no GRANGER_TEST_LIBRETEXTS: run through tools/ios/test.sh")
        }
        let app = try launchCollection(zim, listFromFixture: true)
        let algebra = app.buttons["bk-row-Bookshelves/Mathematics/Algebra"]
        XCTAssertTrue(algebra.waitForExistence(timeout: 30), "a textbook row")
        XCTAssertTrue(algebra.label.contains("8 pages"), algebra.label)
        XCTAssertTrue(algebra.label.contains("Keep the pack to read it"), algebra.label)
        XCTAssertTrue(app.staticTexts["Mathematics"].exists, "its section")
        XCTAssertTrue(app.buttons["bk-row-Bookshelves/Photography/Book:_Digital_Photography_Basics_(Politzer)"].exists, "a textbook in another section")
        let keep = app.buttons["bk-keep-collection"]
        XCTAssertTrue(keep.exists, "Keep the whole collection")
        XCTAssertTrue(keep.label.hasPrefix("Keep the whole collection · ") && !keep.label.hasSuffix(" 0 B"), keep.label)
        algebra.tap()
        XCTAssertTrue(keepAsked(app), "a textbook's tap asks to keep the pack")
        keep.tap()
        XCTAssertTrue(keepAsked(app), "Keep the whole collection asks first")
    }

    /// With no list (Local only here), the screen isn't a dead end: it says so, offers Retry, and still keeps the whole
    /// collection with its size from the catalog.
    func testWithNoListTheCollectionStillOffersKeep() throws {
        guard let zim = ProcessInfo.processInfo.environment["GRANGER_TEST_LIBRETEXTS"], !zim.isEmpty else {
            throw XCTSkip("no GRANGER_TEST_LIBRETEXTS: run through tools/ios/test.sh")
        }
        let app = try launchCollection(zim, listFromFixture: false)
        XCTAssertTrue(app.staticTexts["This collection's list isn't online. Keep the whole collection to read it."].waitForExistence(timeout: 30), "no list")
        XCTAssertTrue(app.buttons["bk-retry"].exists, "Retry")
        let keep = app.buttons["bk-keep-collection"]
        XCTAssertTrue(keep.exists, "Keep the whole collection, still")
        XCTAssertTrue(keep.label.hasPrefix("Keep the whole collection · ") && !keep.label.hasSuffix(" 0 B"), keep.label)
        keep.tap()
        XCTAssertTrue(keepAsked(app), "it asks first")
    }
}
