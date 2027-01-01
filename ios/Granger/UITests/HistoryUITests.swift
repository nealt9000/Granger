import XCTest

/// GRA-239: History and Saved on the iPhone: what's read is listed, the reader's star saves, the filter and Clear
/// history work, and with Local only on an article that isn't kept is greyed and offers what it would take.
final class HistoryUITests: XCTestCase {
    override func setUp() { continueAfterFailure = false; CleanData.renew() }
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }

    private func launch(localOnly: Bool, _ extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-wikiLanguage", "en",
                                                "-localOnly", localOnly ? "YES" : "NO"] + extra
        app.launch()
        return app
    }

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"] else { return }
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: "\(dir)/\(name).png"))
    }

    private func openHistory(_ app: XCUIApplication) {
        let menu = app.buttons["recently-open"].firstMatch
        XCTAssertTrue(menu.waitForExistence(timeout: 20), "the toolbar menu")
        menu.tap()
        let history = app.buttons["open-history"].firstMatch
        XCTAssertTrue(history.waitForExistence(timeout: 10), "History in the menu")
        history.tap()
        XCTAssertTrue(app.navigationBars["History"].waitForExistence(timeout: 10))
    }

    private func row(_ app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'history-row-'")).firstMatch
    }

    private func wait(_ element: XCUIElement, _ format: String, _ why: String) {
        let done = XCTNSPredicateExpectation(predicate: NSPredicate(format: format), object: element)
        XCTAssertEqual(XCTWaiter.wait(for: [done], timeout: 20), .completed, why)
    }

    func testNothingYet() {
        let app = launch(localOnly: true)
        openHistory(app)
        XCTAssertTrue(app.staticTexts["Nothing opened yet."].waitForExistence(timeout: 10))
        app.segmentedControls.buttons["Saved"].tap()
        XCTAssertTrue(app.staticTexts["No saved articles yet. Tap the star while reading to save one."].waitForExistence(timeout: 10))
        shot(app, "history-empty")
    }

    func testReadStarFilterGreyAndClear() throws {
        guard ProcessInfo.processInfo.environment["GRANGER_TEST_NETWORK"] == "1" else { throw XCTSkip("needs the network") }
        var app = launch(localOnly: false, ["-debugOpen", "en:Moon", "-debugReader", "YES"])
        let star = app.buttons["reader-save"]
        XCTAssertTrue(star.waitForExistence(timeout: 30), "the reader's star")
        XCTAssertTrue(app.webViews.firstMatch.staticTexts["Moon"].firstMatch.waitForExistence(timeout: 30), "the article")
        XCTAssertEqual(star.label, "Add bookmark")
        star.tap()
        wait(star, "label == 'Remove bookmark'", "starred")
        shot(app, "history-reader-star")
        app.buttons["reader-more"].tap()
        XCTAssertTrue(app.buttons["Find in page"].waitForExistence(timeout: 10), "Find in page under ⋯")
        shot(app, "history-reader-more")
        app.terminate()

        // Online: listed, not greyed.
        app = launch(localOnly: false)
        openHistory(app)
        XCTAssertTrue(row(app).waitForExistence(timeout: 20), "the article in History")
        XCTAssertTrue(row(app).label.hasPrefix("Moon"), row(app).label)
        XCTAssertFalse(row(app).label.contains("Needs internet"), "online: as it is")
        app.segmentedControls.buttons["Saved"].tap()
        XCTAssertTrue(row(app).waitForExistence(timeout: 10), "the article in Saved")
        app.segmentedControls.buttons["History"].tap()
        let filter = app.textFields["history-filter"]
        filter.tap()
        filter.typeText("zzzz")
        XCTAssertTrue(app.staticTexts["Nothing in History matches."].waitForExistence(timeout: 10))
        shot(app, "history-no-match")
        app.terminate()

        // Local only, just read: it's saved for now, so it opens and isn't greyed (Android's `openable`).
        app = launch(localOnly: true)
        openHistory(app)
        XCTAssertTrue(row(app).waitForExistence(timeout: 20))
        XCTAssertFalse(row(app).label.contains("Needs internet"), "saved for now: as it is")
        app.terminate()

        // Saved for now emptied: greyed, and a tap offers what it would take.
        app = launch(localOnly: true, ["-debugClearSaved", "YES"])
        openHistory(app)
        XCTAssertTrue(row(app).waitForExistence(timeout: 20))
        wait(row(app), "label CONTAINS 'Needs internet'", "greyed with Local only")
        shot(app, "history-greyed")
        row(app).tap()
        XCTAssertTrue(app.buttons["would-take-keep"].waitForExistence(timeout: 20), "what it would take")
        shot(app, "history-would-take")
        app.buttons["would-take-keep"].tap()

        XCTAssertTrue(app.buttons["history-more"].waitForExistence(timeout: 10))
        app.buttons["history-more"].tap()
        app.buttons["Clear history"].tap()
        let alert = app.alerts["Clear history?"]
        XCTAssertTrue(alert.waitForExistence(timeout: 10), "it asks first")
        shot(app, "history-clear")
        alert.buttons["Clear"].tap()
        XCTAssertTrue(app.staticTexts["Nothing opened yet."].waitForExistence(timeout: 10), "cleared")
        app.segmentedControls.buttons["Saved"].tap()
        XCTAssertTrue(row(app).waitForExistence(timeout: 10), "saved stays")
        app.buttons["history-unsave-Moon"].tap()
        XCTAssertTrue(app.staticTexts["No saved articles yet. Tap the star while reading to save one."].waitForExistence(timeout: 10))
    }

    /// A kept pack's page opens with Local only on: listed as it is, and a tap opens it.
    func testAPackPageInHistoryOpensOffline() throws {
        guard let zim = ProcessInfo.processInfo.environment["GRANGER_TEST_LIBRETEXTS"], !zim.isEmpty else {
            throw XCTSkip("no GRANGER_TEST_LIBRETEXTS: run through tools/ios/test.sh")
        }
        var app = launch(localOnly: true, ["-debugPack", zim, "-debugPackPage", "index/book_13"])
        XCTAssertTrue(app.buttons["reader-save"].waitForExistence(timeout: 30), "the star on a pack page")
        XCTAssertTrue(app.webViews.firstMatch.links["Start reading"].waitForExistence(timeout: 30), "the page")
        app.terminate()
        app = launch(localOnly: true)
        openHistory(app)
        XCTAssertTrue(row(app).waitForExistence(timeout: 20), "the pack page in History")
        XCTAssertFalse(row(app).label.contains("Needs internet"), row(app).label)
        shot(app, "history-pack-page")
        row(app).tap()
        XCTAssertTrue(app.buttons["reader-save"].waitForExistence(timeout: 30), "it opens")
    }
}
