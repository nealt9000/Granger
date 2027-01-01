import XCTest

/// The study plans (GRA-209, GRA-219, GRA-232): Home's Today card, the plan list and the plan page. The tests that
/// get books from the public release run only when GRANGER_TEST_NETWORK is set.
final class StudyUITests: XCTestCase {
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"], !dir.isEmpty else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    private func launch(localOnly: Bool = true, _ extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", localOnly ? "YES" : "NO",
                                                "-wikiLanguage", "en", "-homeOrder", "today,continue,readiness,timeline,feeds", "-homeHidden", "()"] + extra
        app.launch()
        return app
    }

    private func element(_ app: XCUIApplication, _ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    @discardableResult
    private func tap(_ app: XCUIApplication, _ id: String, _ what: String) -> XCUIElement {
        let target = element(app, id)
        XCTAssertTrue(app.reveal(target), what)
        target.tap()
        return target
    }

    private func words(_ app: XCUIApplication, _ text: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    /// From Home's card to a plan at your own pace: the list, the plan page, Done and Undo, back to the card.
    func testAPlanIsChosenReadAndMarkedDone() {
        let app = launch()
        XCTAssertTrue(element(app, "today-choose").waitForExistence(timeout: 30), "the card offers a plan")
        shot(app, "study-home-none")
        tap(app, "today-choose", "Choose a plan")
        for id in ["mcheyne-1842", "granger-city-of-god", "granger-socrates", "granger-friendship", "granger-meditations"] {
            XCTAssertTrue(app.reveal(element(app, "plan-row-\(id)")), id)
        }
        shot(app, "study-plans")
        tap(app, "plan-row-granger-meditations", "Marcus Aurelius")
        XCTAssertTrue(words(app, "Needs:").waitForExistence(timeout: 20), "what the plan needs")
        XCTAssertFalse(words(app, "a Bible").exists, "no Bible is asked for")
        XCTAssertTrue(words(app, "12 sessions").exists)
        shot(app, "study-plan-meditations")
        tap(app, "plan-start", "Start this plan")
        tap(app, "today-done", "Done")
        XCTAssertTrue(words(app, "Done: Book 1").waitForExistence(timeout: 10), "Undo stays for the day")
        XCTAssertTrue(words(app, "Session 2 of 12").exists)
        shot(app, "study-plan-session2")
        XCTAssertTrue(app.reveal(element(app, "unit-s1")), "all sessions")
        element(app, "unit-s1").tap()
        XCTAssertTrue(app.reveal(element(app, "unit-mark")), "the done session can be undone")
        shot(app, "study-plan-sessions")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(words(app, "Session 2 of 12").waitForExistence(timeout: 20), "Home's card follows")
        shot(app, "study-home-sequence")
    }

    /// The dated year from day 1: Done, Undo, what it needs, and stopping keeps the plan's page.
    func testTheYearStartsAtDayOne() {
        let app = launch()
        tap(app, "today-choose", "Choose a plan")
        tap(app, "plan-row-mcheyne-1842", "M’Cheyne")
        XCTAssertTrue(words(app, "Needs: a Bible").waitForExistence(timeout: 20))
        shot(app, "study-plan-mcheyne")
        tap(app, "plan-start-one", "Start from day 1")
        XCTAssertTrue(words(app, "Day 1 of 365").waitForExistence(timeout: 10))
        XCTAssertTrue(words(app, "This plan needs a Bible").exists)
        shot(app, "study-plan-day1")
        tap(app, "today-done", "Done")
        XCTAssertTrue(words(app, "Done for today").waitForExistence(timeout: 10))
        tap(app, "today-undo", "Undo")
        XCTAssertTrue(app.reveal(element(app, "today-done")))
        tap(app, "plan-stop", "Stop this plan")
        XCTAssertTrue(app.reveal(element(app, "plan-start")), "it can be started again")
    }

    /// Five days into a plan with nothing marked: the card says so, and the page marks one or shifts the plan.
    func testMissedDaysCanBeMarkedOrShifted() {
        var utc = Calendar(identifier: .gregorian)
        utc.timeZone = TimeZone(identifier: "UTC")!
        let parts = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: Date())
        let today = Int(utc.date(from: parts)!.timeIntervalSince1970 / 86_400)
        let saved = #"{"active":"mcheyne-1842","plans":{"mcheyne-1842":{"planVersion":1,"started":\#(today - 5),"since":\#(today - 5)}}}"#
        // Launch arguments are read as property lists, and bare JSON reads as nothing: hand it over as a string.
        let app = launch(["-study.progress", "<string>\(saved)</string>"])
        XCTAssertTrue(words(app, "Earlier days not marked done: 5").waitForExistence(timeout: 30))
        shot(app, "study-home-missed")
        tap(app, "today-header", "the plan page")
        XCTAssertTrue(app.reveal(element(app, "plan-shift")), "Shift the plan to today")
        shot(app, "study-plan-missed")
        element(app, "plan-shift").tap()
        XCTAssertTrue(element(app, "plan-shift").waitForNonExistence(timeout: 10), "nothing is behind after the shift")
    }

    private func network() throws {
        try XCTSkipIf((ProcessInfo.processInfo.environment["GRANGER_TEST_NETWORK"] ?? "").isEmpty, "set GRANGER_TEST_NETWORK")
    }

    /// Get the Bible from the card, then open a passage at its address.
    func testGetABibleAndOpenAPassage() throws {
        try network()
        let app = launch(localOnly: false)
        tap(app, "today-choose", "Choose a plan")
        tap(app, "plan-row-mcheyne-1842", "M’Cheyne")
        tap(app, "plan-start-one", "Start from day 1")
        tap(app, "study-get-button", "Get the World English Bible")
        let passage = element(app, "passage-Matt.1")
        XCTAssertTrue(passage.waitForExistence(timeout: 10))
        XCTAssertTrue(passage.wait(for: \.isEnabled, toEqual: true, timeout: 180), "the Bible arrives")
        shot(app, "study-plan-ready")
        // XCTest calls this row not hittable once it has turned from greyed to ready, so touch the screen where it is.
        passage.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 30), "the reader")
        sleep(4)
        shot(app, "study-reader-matthew")
    }

    /// City of God: both volumes with one tap, then a chapter and a verse of Scripture.
    func testCityOfGodGetsBothVolumes() throws {
        try network()
        let app = launch(localOnly: false)
        tap(app, "today-choose", "Choose a plan")
        tap(app, "plan-row-granger-city-of-god", "City of God")
        tap(app, "plan-start", "Start this plan")
        XCTAssertTrue(app.reveal(element(app, "study-get-books-button")))
        shot(app, "study-city-needs")
        tap(app, "study-get-books-button", "Get the books")
        tap(app, "study-get-button", "Get the Bible")
        let chapter = element(app, "passage-volume-1:1.8")
        XCTAssertTrue(chapter.waitForExistence(timeout: 10))
        XCTAssertTrue(chapter.wait(for: \.isEnabled, toEqual: true, timeout: 180), "volume 1 arrives")
        XCTAssertTrue(app.reveal(chapter))
        shot(app, "study-city-ready")
        chapter.tap()
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 30), "the reader")
        sleep(4)
        shot(app, "study-reader-city")
    }

    /// Plato: no Bible asked, all five books with one tap, and a reading that says where it ends.
    func testSocratesGetsFiveBooksAndSaysWhereAReadingEnds() throws {
        try network()
        let app = launch(localOnly: false)
        tap(app, "today-choose", "Choose a plan")
        tap(app, "plan-row-granger-socrates", "Plato")
        XCTAssertTrue(words(app, "Needs:").waitForExistence(timeout: 20), "what the plan needs")
        XCTAssertFalse(words(app, "a Bible").exists, "no Bible is asked for")
        tap(app, "plan-start", "Start this plan")
        tap(app, "today-done", "Done")
        tap(app, "study-get-books-button", "Get the books")
        let apology = element(app, "passage-apology:1.1")
        XCTAssertTrue(apology.waitForExistence(timeout: 10))
        XCTAssertTrue(apology.wait(for: \.isEnabled, toEqual: true, timeout: 240), "the books arrive")
        XCTAssertFalse(element(app, "study-get-button").exists, "no Bible is offered")
        XCTAssertTrue(app.reveal(element(app, "passage-iliad:18.1")), "Homer beside Plato")
        XCTAssertTrue(words(app, "Ends with").exists || apology.label.contains("Ends with"), "where the reading ends")
        shot(app, "study-socrates-session2")
        apology.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 30), "the reader")
        sleep(4)
        shot(app, "study-reader-apology")
    }

    func testTheCardAndTheListSpeakSpanish() {
        let app = launch(["-AppleLanguages", "(es)", "-AppleLocale", "es_419"])
        XCTAssertTrue(element(app, "today-choose").waitForExistence(timeout: 30))
        shot(app, "study-es-home")
        tap(app, "today-choose", "Elegir un plan")
        tap(app, "plan-row-granger-socrates", "Plato")
        XCTAssertTrue(words(app, "sesiones").waitForExistence(timeout: 20))
        shot(app, "study-es-plan")
    }
}
