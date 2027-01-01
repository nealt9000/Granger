import XCTest

/// GRA-239: the today widget on a real Home Screen, for each kind of plan, and its tap. It adds a widget to the
/// Simulator's Home Screen, so it runs only when GRANGER_TEST_WIDGET is set.
final class StudyWidgetUITests: XCTestCase {
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private let board = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    private func shot(_ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"], !dir.isEmpty else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/widget-\(name).png"))
    }

    private func launch() -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                                                "-homeOrder", "today,continue,readiness,timeline,feeds", "-homeHidden", "()"]
        app.launch()
        return app
    }

    private func tap(_ app: XCUIApplication, _ id: String) {
        let target = app.descendants(matching: .any).matching(identifier: id).firstMatch
        XCTAssertTrue(app.reveal(target, timeout: 20), id)
        target.tap()
    }

    private func start(_ app: XCUIApplication, _ plan: String, button: String) {
        tap(app, "today-choose")
        tap(app, "plan-row-\(plan)")
        tap(app, button)
        XCTAssertTrue(app.descendants(matching: .any).matching(identifier: "today-done").firstMatch.waitForExistence(timeout: 20), "the plan is on")
    }

    private var widget: XCUIElement {
        board.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'reading' OR identifier CONTAINS 'StudyWidget'")).firstMatch
    }

    private func require(_ element: XCUIElement, _ what: String) {
        if !element.waitForExistence(timeout: 20) {
            shot("failed")
            XCTFail("\(what)\n\(board.debugDescription)")
        }
    }

    private func addWidget() {
        XCUIDevice.shared.press(.home)
        XCUIDevice.shared.press(.home)
        board.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.72)).press(forDuration: 2)
        let edit = board.buttons["Edit"]
        require(edit, "the Home Screen's Edit")
        edit.tap()
        let add = board.buttons["Add Widget"]
        require(add, "Add Widget")
        add.tap()
        let search = board.searchFields.firstMatch
        require(search, "the widget gallery's search")
        search.tap()
        search.typeText("Granger")
        let row = board.cells.matching(NSPredicate(format: "label CONTAINS 'Granger'")).firstMatch
        let text = board.staticTexts["Granger"]
        if row.waitForExistence(timeout: 10) { row.tap() } else { require(text, "Granger in the gallery"); text.tap() }
        let title = board.staticTexts["Today’s reading"]
        for _ in 0..<6 where !(title.exists && title.isHittable) {
            board.coordinate(withNormalizedOffset: CGVector(dx: 0.85, dy: 0.5))
                .press(forDuration: 0.05, thenDragTo: board.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.5)))
        }
        require(title, "the Today's reading widget")
        shot("gallery")
        let confirm = board.buttons.matching(NSPredicate(format: "label CONTAINS 'Add Widget'")).firstMatch
        require(confirm, "the gallery's Add Widget")
        confirm.tap()
        let done = board.buttons["Done"]
        if done.waitForExistence(timeout: 5) { done.tap() }
    }

    /// Home once leaves the app for the page its icon is on; twice is the first page, where the widget is.
    private func firstPage() {
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: 1)
        XCUIDevice.shared.press(.home)
    }

    private func home(_ name: String) {
        // The snapshot is written as the plan changes; WidgetKit draws it a moment later.
        Thread.sleep(forTimeInterval: 2)
        firstPage()
        Thread.sleep(forTimeInterval: 8)
        shot(name)
    }

    func testTheWidgetShowsEachPlanAndItsTapOpensThePlan() throws {
        guard ProcessInfo.processInfo.environment["GRANGER_TEST_WIDGET"] == "1" else { throw XCTSkip("adds a Home Screen widget") }
        var app = launch()
        start(app, "granger-meditations", button: "plan-start")
        addWidget()
        home("own-pace")
        app.activate()
        tap(app, "today-done")
        home("own-pace-done")

        app.terminate()
        CleanData.renew()
        app = launch()
        start(app, "granger-city-of-god", button: "plan-start")
        home("city-of-god")

        app.terminate()
        CleanData.renew()
        app = launch()
        start(app, "mcheyne-1842", button: "plan-start-one")
        home("mcheyne")

        // The tap: granger://plan, from another tab, lands on the plan's page.
        app.activate()
        app.tabBars.buttons["Explore"].tap()
        firstPage()
        Thread.sleep(forTimeInterval: 3)
        require(widget, "the widget on the Home Screen")
        widget.tap()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 15), "the widget opens Granger")
        Thread.sleep(forTimeInterval: 3)
        shot("tapped")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Day 1 of 365'")).firstMatch.waitForExistence(timeout: 20), "the plan's page")
    }
}
