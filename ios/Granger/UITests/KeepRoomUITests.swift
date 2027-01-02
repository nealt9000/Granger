import XCTest

/// GRA-239: Keep this room, on a real room from the live index set (network: TEST_RUNNER_GRANGER_TEST_NETWORK=1).
final class KeepRoomUITests: XCTestCase {
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"], !dir.isEmpty else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/keep-\(name).png"))
    }

    /// GRA-241: once a room's best-known articles are all kept, its sheet says so instead of leaving the row out.
    func testAKeptRoomSaysItsArticlesAreOnThePhone() throws {
        guard ProcessInfo.processInfo.environment["GRANGER_TEST_NETWORK"] == "1" else { throw XCTSkip("needs the network") }
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "NO", "-wikiLanguage", "en"]
        app.launch()
        app.tabBars.buttons["Explore"].tap()
        let door = app.buttons["door-film"]
        XCTAssertTrue(app.reveal(door, timeout: 60), "the Film & TV door")
        door.tap()
        let room = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'room-' AND NOT (identifier BEGINSWITH 'room-plate-')")).firstMatch
        _ = room.waitForExistence(timeout: 120)
        XCTAssertTrue(app.reveal(room, timeout: 5), "the subject's rooms")
        room.tap()
        let keep = app.buttons["keep-room"]
        XCTAssertTrue(keep.waitForExistence(timeout: 60), "Keep this room")
        keep.tap()
        let articles = app.buttons["keep-room-articles"]
        XCTAssertTrue(app.reveal(articles, timeout: 10), "the room's best-known articles")
        articles.tap()
        XCTAssertTrue(app.staticTexts["keep-room-progress"].waitForExistence(timeout: 10))
        XCTAssertTrue(keep.waitForExistence(timeout: 420), "kept: the row is back, for the packs")
        keep.tap()
        let said = app.staticTexts["keep-room-on-phone"]
        XCTAssertTrue(app.reveal(said, timeout: 20), "says they're on the phone")
        XCTAssertFalse(app.buttons["keep-room-articles"].exists)
        shot(app, "5-all-kept")
    }

    func testARoomOffersItsArticlesAndSaysHowFarItHasGot() throws {
        guard ProcessInfo.processInfo.environment["GRANGER_TEST_NETWORK"] == "1" else { throw XCTSkip("needs the network") }
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "NO", "-wikiLanguage", "en"]
        app.launch()
        app.tabBars.buttons["Explore"].tap()
        XCTAssertTrue(app.buttons["open-spread"].waitForExistence(timeout: 60), "Explore's landing")
        let door = app.buttons["door-film"]
        XCTAssertTrue(app.reveal(door), "the Film & TV door")
        door.tap()
        let room = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'room-' AND NOT (identifier BEGINSWITH 'room-plate-')")).firstMatch
        _ = room.waitForExistence(timeout: 120)
        XCTAssertTrue(app.reveal(room, timeout: 5), "the subject's rooms")
        room.tap()
        let keep = app.buttons["keep-room"]
        XCTAssertTrue(keep.waitForExistence(timeout: 60), "Keep this room")
        shot(app, "1-room")
        keep.tap()
        let articles = app.buttons["keep-room-articles"]
        XCTAssertTrue(app.reveal(articles, timeout: 10), "the room's best-known articles")
        shot(app, "2-sheet")
        articles.tap()
        XCTAssertTrue(app.staticTexts["keep-room-progress"].waitForExistence(timeout: 10), "how far it has got")
        shot(app, "3-keeping")
        // A first article kept.
        let started = app.staticTexts.matching(NSPredicate(format: "label MATCHES 'Keeping · [1-9][0-9]* of [0-9]+'")).firstMatch
        XCTAssertTrue(started.waitForExistence(timeout: 90), "an article is kept")
        // The list outlasts the app: closed and opened again, the room is still being kept.
        app.terminate()
        app.launchArguments = ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "NO", "-wikiLanguage", "en"]
        app.launch()
        app.tabBars.buttons["Explore"].tap()
        if !app.staticTexts["keep-room-progress"].waitForExistence(timeout: 5) {
            if app.reveal(door) { door.tap() }
            if app.reveal(room, timeout: 60) { room.tap() }
        }
        XCTAssertTrue(app.staticTexts["keep-room-progress"].waitForExistence(timeout: 30), "still keeping after a relaunch")
        shot(app, "4-resumed")
        app.buttons["Cancel"].firstMatch.tap()
        XCTAssertTrue(keep.waitForExistence(timeout: 30), "cancelled: Keep this room again")
    }
}
