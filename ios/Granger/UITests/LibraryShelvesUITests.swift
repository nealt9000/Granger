import XCTest

/// Plan LB: Library's shelves. A test catalog (`-debugCatalog`, unsigned) puts a featured pack on Medicine & first aid,
/// an untagged game wiki on Games & hobbies and a 220 GB pack on Food, water & survival; no network.
final class LibraryShelvesUITests: XCTestCase {
    /// Plan LB3 round 3: the next run (the unit tests' host is this app) doesn't inherit this class's data.
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"] else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    private func entry(_ id: String, _ title: String, domain: String?, size: Int64, featured: Bool = false, description: String, bookList: Bool = false) -> String {
        let domainField = (domain.map { "\"domain\": \"\($0)\"," } ?? "") + (bookList
            ? "\"sidecars\": [{\"kind\": \"gbooks\", \"url\": \"https://example.invalid/\(id).gbooks\", \"sha256\": \"\(String(repeating: "0", count: 64))\", \"sizeBytes\": 1000, \"schemaVersion\": 1}],"
            : "")
        return """
        {"id": "\(id)", "title": "\(title)", "description": "\(description)", "category": "test", "language": "eng", "sizeBytes": \(size),
         "sha256": "\(String(repeating: "0", count: 64))", "urls": ["https://download.kiwix.org/zim/other/\(id)_2026-11.zim"],
         "snapshotDate": "2026-11-01", "license": "CC0", "hasFulltextIndex": true, "zimUuid": "u-\(id)", "zimName": "\(id)",
         \(domainField) "featured": \(featured)}
        """
    }

    private func launch(_ extra: [String] = []) throws -> XCUIApplication {
        let json = """
        {"formatVersion": 1, "generatedAt": "2026-12-02T00:00:00Z", "packs": [
          \(entry("lbtest_medicine", "Test Medical Encyclopedia", domain: "medicine", size: 2_000_000_000, featured: true, description: "A test medical encyclopedia")),
          \(entry("lbtest_games", "Test Game Wiki", domain: nil, size: 90_000_000, description: "A test game wiki")),
          \(entry("lbtest_survivor", "Test Survivor Library", domain: "food", size: 220_000_000_000, description: "Pre-industrial know-how")),
          \(entry("lbtest_canning", "Test Canning Guide", domain: "food", size: 19_787_133, description: "Eight small parts", bookList: true))
        ]}
        """
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("lb-catalog-\(UUID().uuidString.prefix(6)).json")
        try json.write(to: file, atomically: true, encoding: .utf8)
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugCatalog", file.path] + extra
        app.launch()
        let tab = app.tabBars.buttons["Library"]
        XCTAssertTrue(tab.waitForExistence(timeout: 20), "the Library tab")
        tab.tap()
        return app
    }

    private func reveal(_ element: XCUIElement, in app: XCUIApplication) -> Bool {
        for _ in 0..<8 where !(element.exists && element.isHittable) { app.swipeUp() }
        return element.waitForExistence(timeout: 5)
    }

    /// The shelves sit under Reading now in the website's order, each with its card line; a shelf lists its packs, and a
    /// pack opens to a sheet offering to look through it online or keep it whole with its size.
    func testTheShelvesOpenToTheirPacks() throws {
        let app = try launch()
        let medicine = app.buttons["lb-tile-medicine"]
        XCTAssertTrue(medicine.waitForExistence(timeout: 30), "Medicine & first aid's tile")
        XCTAssertTrue(medicine.label.contains("The clinic you carry."), medicine.label)
        XCTAssertTrue(medicine.label.contains("1 pack"), medicine.label)
        let games = app.buttons["lb-tile-games"]
        XCTAssertTrue(reveal(games, in: app), "Games & hobbies' tile, last")
        XCTAssertTrue(games.label.contains("For the rest of the week."), games.label)
        shot(app, "lb-library-top")
        games.tap()
        XCTAssertTrue(app.buttons["lb-pack-lbtest_games"].waitForExistence(timeout: 20), "an untagged pack is on Games & hobbies")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(medicine.waitForExistence(timeout: 10) || reveal(medicine, in: app))
        if !medicine.isHittable { for _ in 0..<6 where !medicine.isHittable { app.swipeDown() } }
        medicine.tap()
        let pack = app.buttons["lb-pack-lbtest_medicine"]
        XCTAssertTrue(pack.waitForExistence(timeout: 20), "the shelf's pack")
        XCTAssertTrue(pack.label.contains("Online"), pack.label)
        shot(app, "lb-shelf")
        pack.tap()
        let keep = app.buttons["lb-sheet-keep"]
        XCTAssertTrue(keep.waitForExistence(timeout: 10), "the pack's sheet")
        XCTAssertTrue(keep.label.hasPrefix("Keep the whole pack · "), keep.label)
        XCTAssertTrue(app.buttons["lb-sheet-look"].exists, "Look through it online: Kiwix hosts it")
        shot(app, "lb-pack-sheet")
    }

    /// A pack over 20 GB says it's very large on its shelf and offers Browse.
    func testAVeryLargePackSaysSo() throws {
        let app = try launch()
        let food = app.buttons["lb-tile-food"]
        XCTAssertTrue(food.waitForExistence(timeout: 30), "Food, water & survival's tile")
        food.tap()
        let pack = app.buttons["lb-pack-lbtest_survivor"]
        XCTAssertTrue(pack.waitForExistence(timeout: 20), "the very large pack")
        XCTAssertTrue(pack.label.contains("very large"), pack.label)
        XCTAssertTrue(pack.label.contains("Browse"), pack.label)
        pack.tap()
        let keep = app.buttons["lb-sheet-keep"]
        XCTAssertTrue(keep.waitForExistence(timeout: 10), "its sheet")
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label BEGINSWITH %@", "This pack is ")).firstMatch.exists, "the very large line")
        shot(app, "lb-big-sheet")
    }

    /// Walkthrough 1: every shelf tile is one height (not just per row), [extra] setting the text size or language.
    private func assertTilesOneHeight(_ app: XCUIApplication) {
        let ids = ["medicine", "food", "making", "science", "technology", "maps", "reference", "literature", "thought", "games"]
        XCTAssertTrue(app.buttons["lb-tile-medicine"].waitForExistence(timeout: 30), "the shelf tiles")
        var heights: [String: CGFloat] = [:]
        for id in ids {
            let tile = app.buttons["lb-tile-\(id)"]
            XCTAssertTrue(reveal(tile, in: app), id)
            heights[id] = tile.frame.height
        }
        XCTAssertEqual(Set(heights.values.map { Int($0.rounded()) }).count, 1, "\(heights)")
    }

    func testTheShelfTilesAreOneHeight() throws {
        let app = try launch()
        assertTilesOneHeight(app)
    }

    func testTheShelfTilesAreOneHeightInALargeTextSize() throws {
        let app = try launch(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"])
        assertTilesOneHeight(app)
        shot(app, "lb-library-top-large")
    }

    /// App language Español: Library's top in Spanish (the shelf names and card lines come from the shared model).
    func testLibraryTopInSpanish() throws {
        let app = XCUIApplication()
        let json = """
        {"formatVersion": 1, "generatedAt": "2026-12-02T00:00:00Z", "packs": [
          \(entry("lbtest_survivor", "Test Survivor Library", domain: "food", size: 220_000_000_000, description: "Pre-industrial know-how"))
        ]}
        """
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("lb-catalog-es-\(UUID().uuidString.prefix(6)).json")
        try json.write(to: file, atomically: true, encoding: .utf8)
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugCatalog", file.path, "-AppleLanguages", "(es)", "-AppleLocale", "es_419"]
        app.launch()
        let tab = app.tabBars.buttons["Biblioteca"]
        XCTAssertTrue(tab.waitForExistence(timeout: 20), "the Library tab in Spanish")
        tab.tap()
        let food = app.buttons["lb-tile-food"]
        XCTAssertTrue(food.waitForExistence(timeout: 30), "Food's tile")
        XCTAssertTrue(food.label.contains("Comida, agua y supervivencia"), food.label)
        XCTAssertTrue(food.label.contains("La semana después de la tormenta."), food.label)
        XCTAssertTrue(food.label.contains("paquete"), food.label)
        assertTilesOneHeight(app)
        shot(app, "lb-library-top-es")
    }

    /// Walkthrough 1: a book pack under 100 MB (USDA's canning guide, eight parts) is one item: its sheet keeps it whole
    /// with its size, and it doesn't open as a list of its parts.
    func testASmallBookPackIsOneItem() throws {
        let app = try launch()
        let food = app.buttons["lb-tile-food"]
        XCTAssertTrue(food.waitForExistence(timeout: 30), "Food, water & survival's tile")
        food.tap()
        let pack = app.buttons["lb-pack-lbtest_canning"]
        XCTAssertTrue(pack.waitForExistence(timeout: 20), "the small book pack")
        XCTAssertFalse(pack.label.contains("Browse"), pack.label)
        pack.tap()
        let keep = app.buttons["lb-sheet-keep"]
        XCTAssertTrue(keep.waitForExistence(timeout: 10), "its sheet, not its parts")
        XCTAssertTrue(keep.label.hasPrefix("Keep the whole pack · "), keep.label)
        XCTAssertTrue(keep.label.contains("MB"), keep.label)
    }
}
