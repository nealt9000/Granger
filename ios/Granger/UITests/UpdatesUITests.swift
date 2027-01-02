import XCTest

/// GRA-243 on iPhone: what's on the phone and out of date, and a subject's book collections. A test catalog
/// (`-debugCatalog`, unsigned) lists a newer test pack than `-debugOldPack` says was downloaded. No network.
final class UpdatesUITests: XCTestCase {
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private static let cooking = "66400cc6-9505-f370-89ac-7a801f583cd8"
    private static let knots = "d96d70af-e997-af90-1660-e22e462777f0"

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"] else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    private func env(_ key: String) throws -> String {
        guard let v = ProcessInfo.processInfo.environment[key], !v.isEmpty else { throw XCTSkip("no \(key): run through tools/ios/test.sh") }
        return v
    }

    private func catalog(size: Int64 = 15_774_733) throws -> String {
        let one = String(repeating: "1", count: 64)
        let json = """
        {"formatVersion": 1, "generatedAt": "2026-12-04T00:00:00Z", "packs": [
          {"id": "based_cooking", "title": "Based Cooking", "description": "Recipes", "category": "test", "language": "eng",
           "sizeBytes": \(size), "sha256": "\(one)", "urls": ["https://download.kiwix.org/zim/other/based.cooking_en_all_2026-11.zim"],
           "snapshotDate": "2026-11-01", "license": "CC0", "hasFulltextIndex": true, "zimUuid": "new-cooking",
           "zimName": "based.cooking_en_all", "domain": "food"},
          {"id": "knots", "title": "A Library of Knots", "description": "Knots", "category": "test", "language": "eng",
           "sizeBytes": 1000000, "sha256": "\(one)", "urls": ["https://download.kiwix.org/zim/other/knots_2026-11.zim"],
           "snapshotDate": "2026-11-01", "license": "CC0", "hasFulltextIndex": true, "zimUuid": "\(Self.knots)",
           "zimName": "knots", "domain": "craft", "subjects": ["history"]}
        ]}
        """
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("updates-catalog-\(UUID().uuidString.prefix(6)).json")
        try json.write(to: file, atomically: true, encoding: .utf8)
        return file.path
    }

    private func launch(_ catalog: String, _ extra: [String]) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-debugCatalog", catalog] + extra
        app.launch()
        return app
    }

    private func old() throws -> [String] { ["-debugPack", try env("GRANGER_TEST_ZIM"), "-debugOldPack", "based_cooking"] }

    /// Home's card opens Updates; Update all queues the new version (held by Local only, so it stays "Updating"); the
    /// card's close keeps it closed.
    func testHomeCardAndUpdateAll() throws {
        let app = launch(try catalog(), try old())
        let card = app.buttons["updates-card-open"]
        XCTAssertTrue(app.reveal(card, timeout: 40), "the updates card")
        XCTAssertTrue(card.label.contains("1 pack has an update"), card.label)
        shot(app, "updates-home-card")
        card.tap()
        let all = app.buttons["updates-all"]
        XCTAssertTrue(all.waitForExistence(timeout: 20), "Update all")
        XCTAssertTrue(app.buttons["update-based_cooking"].isEnabled)
        shot(app, "updates-screen")
        all.tap()
        XCTAssertTrue(app.descendants(matching: .any)["updating-based_cooking"].waitForExistence(timeout: 20), "on its way")
        XCTAssertTrue(all.waitForNonExistence(timeout: 10))
        shot(app, "updates-updating")
    }

    func testClosedCardStaysClosed() throws {
        let app = launch(try catalog(), try old())
        let close = app.buttons["updates-card-close"]
        XCTAssertTrue(app.reveal(close, timeout: 40), "the card's close")
        close.tap()
        XCTAssertTrue(app.buttons["updates-card-open"].waitForNonExistence(timeout: 10))
    }

    /// An update that doesn't fit says how much more it needs, and isn't offered.
    func testNoRoomForTheUpdate() throws {
        let app = launch(try catalog(size: 9_000_000_000_000), try old())
        let card = app.buttons["updates-card-open"]
        XCTAssertTrue(app.reveal(card, timeout: 40), "the updates card")
        card.tap()
        let update = app.buttons["update-based_cooking"]
        XCTAssertTrue(update.waitForExistence(timeout: 20))
        XCTAssertFalse(update.isEnabled)
        XCTAssertFalse(app.buttons["updates-all"].exists)
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'more space'")).firstMatch.exists)
        shot(app, "updates-no-room")
    }

    /// The daily check with a new update posts a notification, once allowed. Tapping it isn't tested: pulled down this way
    /// the Simulator shows the lock screen's list, where neither a tap nor a hold on the notice did anything.
    func testCheckPostsNotification() throws {
        let app = launch(try catalog(), try old())
        let offer = app.buttons["updates-offer"]
        XCTAssertTrue(app.reveal(offer, timeout: 40), "the card's offer of notifications")
        offer.tap()
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allow = springboard.buttons["Allow"]
        XCTAssertTrue(allow.waitForExistence(timeout: 10), "the system's question")
        allow.tap()
        XCTAssertTrue(offer.waitForNonExistence(timeout: 10))
        // The Simulator never schedules the daily task: relaunch and run the check itself. Local only off lets it run;
        // the catalog is still the local test file.
        app.terminate()
        if let i = app.launchArguments.firstIndex(of: "-localOnly") { app.launchArguments[i + 1] = "NO" }
        app.launchArguments += ["-debugUpdateCheck", "YES"]
        app.launch()
        XCTAssertTrue(app.buttons["updates-card-open"].waitForExistence(timeout: 40) || app.tabBars.buttons["Home"].exists)
        sleep(5)
        let top = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.0))
        top.press(forDuration: 0.1, thenDragTo: springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.1, dy: 0.8)))
        let notice = springboard.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'has an update'")).firstMatch
        XCTAssertTrue(notice.waitForExistence(timeout: 20), "the notification")
        shot(springboard, "updates-notification")
    }

    func testSettingsSwitch() throws {
        let app = launch(try catalog(), [])
        app.tabBars.buttons["Home"].tap()
        let settings = app.buttons["Settings"].firstMatch
        XCTAssertTrue(settings.waitForExistence(timeout: 20))
        settings.tap()
        let toggle = app.switches["settings-updates"]
        XCTAssertTrue(app.reveal(toggle, swipes: 20, timeout: 10), "Tell me about updates")
        XCTAssertEqual(toggle.value as? String, "1")
        shot(app, "updates-settings")
    }

    /// A subject's page lists the installed book collections the catalog files on it.
    func testSubjectListsBookCollections() throws {
        let app = launch(try catalog(), ["-debugPack", try env("GRANGER_TEST_BOOKPACK")])
        app.tabBars.buttons["Explore"].tap()
        let door = app.buttons["door-history"]
        XCTAssertTrue(app.reveal(door, swipes: 12, timeout: 40), "History, for its book collection")
        door.tap()
        let collection = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'subject-collection-'")).firstMatch
        XCTAssertTrue(app.reveal(collection, timeout: 20), "the book collection")
        shot(app, "subject-collections")
        collection.tap()
        XCTAssertTrue(app.descendants(matching: .any)["collection-provenance"].waitForExistence(timeout: 20), "the collection's screen")
        shot(app, "subject-collection-opened")
    }
}
