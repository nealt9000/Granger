import XCTest

/// Plan LB2: Library's two sides. A test catalog (`-debugCatalog`, unsigned) lists the test pack (based.cooking) on Food,
/// water & survival; `-debugPack` puts it on the phone and `-debugPackPage` reads one of its pages. No network.
final class OnThisPhoneUITests: XCTestCase {
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private static let packId = "66400cc6-9505-f370-89ac-7a801f583cd8"

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"] else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    private func env(_ key: String) throws -> String {
        guard let v = ProcessInfo.processInfo.environment[key], !v.isEmpty else { throw XCTSkip("no \(key)") }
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
