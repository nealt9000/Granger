import XCTest

/// GRA-128 on iPhone: an archive.org scan's text reads without its running heads, page numbers and line-end hyphens.
final class ScanCleanupUITests: XCTestCase {
    private func shot(_ app: XCUIApplication, _ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"], !dir.isEmpty else { return }
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/\(name).png"))
    }

    func testAScansHeadsAndBrokenWordsAreGoneFromTheReader() throws {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", "YES", "-wikiLanguage", "en",
                               "-reading.theme", "APP", "-debugScanSample", "YES"]
        app.launch()
        let notice = app.staticTexts["debug-import-notice"]
        XCTAssertTrue(notice.waitForExistence(timeout: 60), "the text is filed")
        XCTAssertEqual(notice.label, "scan: filed")
        let text = app.webViews.staticTexts.matching(NSPredicate(format: "label CONTAINS 'determination'")).firstMatch
        XCTAssertTrue(text.waitForExistence(timeout: 30), "the broken word is whole again")
        XCTAssertEqual(app.webViews.staticTexts.matching(NSPredicate(format: "label CONTAINS 'deter-'")).count, 0, "no half words")
        XCTAssertEqual(app.webViews.staticTexts.matching(NSPredicate(format: "label MATCHES '.*RIVER +ROAD[.] +1[1-9].*'")).count, 0, "no running heads")
        shot(app, "scan-clean")
    }
}
