import XCTest

/// Plan I8 Task 1, Neal's Simulator findings, round 1: each fix walked as Neal found it.
final class I8FindingsUITests: XCTestCase {
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private func env(_ key: String) throws -> String {
        guard let v = ProcessInfo.processInfo.environment[key], !v.isEmpty else { throw XCTSkip("no \(key)") }
        return v
    }

    private func launch(_ extra: [String], online: Bool = true) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = CleanData.args + ["-onboarding.done", "YES", "-privacySeen", "YES", "-localOnly", online ? "NO" : "YES", "-wikiLanguage", "en"] + extra
        app.launch()
        return app
    }

    private func shot(_ app: XCUIApplication, _ name: String) {
        if let dir = ProcessInfo.processInfo.environment["GRANGER_SHOTS"], !dir.isEmpty {
            try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
            try? app.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir + "/i8-\(name).png"))
        }
    }

    /// Explore › Film & TV › its first room.
    private func filmRoom(_ app: XCUIApplication) {
        app.tabBars.buttons["Explore"].tap()
        XCTAssertTrue(app.buttons["open-spread"].waitForExistence(timeout: 60), "Explore's landing")
        let door = app.buttons["door-film"]
        XCTAssertTrue(app.reveal(door), "the Film & TV door")
        door.tap()
        let room = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'room-' AND NOT (identifier BEGINSWITH 'room-plate-')")).firstMatch
        XCTAssertTrue(app.reveal(room, timeout: 30), "the subject's rooms")
        room.tap()
        XCTAssertTrue(app.reveal(app.buttons["view-Plates"], timeout: 30), "the room")
    }

    /// F6: Explore › Film & TV › a room: each step of the trail goes back to its place.
    func testTrailStepsGoBack() {
        let app = launch([])
        filmRoom(app)
        let subject = app.buttons["trail-step-1"]
        XCTAssertTrue(app.reveal(subject), "the trail's subject step")
        XCTAssertEqual(subject.label, "Film & TV")
        shot(app, "f6-room")
        subject.tap()
        XCTAssertTrue(app.reveal(app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'room-'")).firstMatch, timeout: 20), "back on the subject")
        XCTAssertFalse(app.buttons["view-Plates"].exists, "the room is gone")
        let explore = app.buttons["trail-step-0"]
        XCTAssertTrue(app.reveal(explore), "the trail's Explore step")
        explore.tap()
        XCTAssertTrue(app.buttons["open-spread"].waitForExistence(timeout: 20), "back on Explore's landing")
        XCTAssertFalse(app.buttons["trail-step-0"].exists, "nothing of the subject left on screen")
    }

    /// F8: a tab tapped opens at its start (Android's rail), and so does the tab you're on.
    func testTabTapsOpenAtTheStart() {
        let app = launch([])
        app.tabBars.buttons["Explore"].tap()
        XCTAssertTrue(app.buttons["open-spread"].waitForExistence(timeout: 60))
        let door = app.buttons["door-film"]
        XCTAssertTrue(app.reveal(door))
        door.tap()
        XCTAssertTrue(app.buttons["trail-step-0"].waitForExistence(timeout: 30), "in a subject")
        app.tabBars.buttons["Home"].tap()
        app.tabBars.buttons["Explore"].tap()
        XCTAssertTrue(app.buttons["open-spread"].waitForExistence(timeout: 10), "Explore at its start after another tab")
        XCTAssertFalse(app.buttons["trail-step-0"].exists, "the subject isn't kept")
        XCTAssertTrue(app.reveal(door))
        door.tap()
        XCTAssertTrue(app.buttons["trail-step-0"].waitForExistence(timeout: 30), "in a subject again")
        app.tabBars.buttons["Explore"].tap()
        XCTAssertTrue(app.buttons["open-spread"].waitForExistence(timeout: 10), "the tab you're on, tapped, goes to its start")
    }

    /// F1: an article plate carries its mark: read once, it shows saved for now (a ring), as on Android.
    func testExplorePlatesShowTheirMark() {
        let app = launch([])
        filmRoom(app)
        let plate = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'room-plate-'")).firstMatch
        XCTAssertTrue(app.reveal(plate, timeout: 30), "the room's plates")
        let id = plate.identifier
        XCTAssertEqual(plate.value as? String ?? "", "", "not read yet: no mark")
        plate.tap()
        let read = app.buttons["read-full"]
        XCTAssertTrue(read.waitForExistence(timeout: 30), "the topic page")
        read.tap()
        XCTAssertTrue(app.webViews.firstMatch.waitForExistence(timeout: 20), "the article")
        sleep(4)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(read.waitForExistence(timeout: 10))
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let again = app.buttons[id]
        XCTAssertTrue(app.reveal(again, timeout: 10), "the plate again")
        let saved = NSPredicate(format: "value == %@", "Saved for now")
        expectation(for: saved, evaluatedWith: again)
        waitForExpectations(timeout: 15)
        shot(app, "f1-room-marked")
    }

    /// F11: a reader whose bars are hidden has a Back button; it closes the reader and the tab bar comes back.
    func testHiddenBarsKeepAWayOut() {
        let app = launch(["-debugOpen", "en:Moon", "-debugReader", "YES"])
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.waitForExistence(timeout: 30), "the reader")
        sleep(3)
        XCTAssertFalse(app.buttons["chrome-back"].exists, "bars shown: no extra Back")
        // A tap on plain words in the middle of the page hides the bars (a link or a picture doesn't).
        let back = app.buttons["chrome-back"]
        for y in [0.55, 0.62, 0.7, 0.48, 0.78, 0.4] where !back.exists {
            web.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: y)).tap()
            _ = back.waitForExistence(timeout: 2)
        }
        XCTAssertTrue(back.exists, "bars hidden: a Back button")
        XCTAssertFalse(app.tabBars.buttons["Home"].isHittable, "the tab bar hidden with them")
        shot(app, "f11-hidden")
        back.tap()
        XCTAssertTrue(app.buttons["read-full"].waitForExistence(timeout: 10), "back on the topic page")
        XCTAssertTrue(app.tabBars.buttons["Home"].waitForExistence(timeout: 5) && app.tabBars.buttons["Home"].isHittable, "the tab bar is back")
    }

    /// F11 in the e-book reader: a page turn hides the bars; Back closes the book and the tab bar comes back.
    func testBookReaderHiddenBarsKeepAWayOut() throws {
        let epub = try env("GRANGER_TEST_EPUB")
        let app = launch(["-reading.font_scale", "1.0", "-reading.theme", "APP", "-debugBook", epub], online: false)
        XCTAssertTrue(app.descendants(matching: .any)["book-page"].waitForExistence(timeout: 30), "the book")
        sleep(3)
        let back = app.buttons["chrome-back"]
        for _ in 0..<3 where !back.exists {
            app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)).tap()
            _ = back.waitForExistence(timeout: 3)
        }
        XCTAssertTrue(back.exists, "bars hidden: a Back button")
        back.tap()
        XCTAssertTrue(app.tabBars.buttons["Library"].waitForExistence(timeout: 10) && app.tabBars.buttons["Library"].isHittable, "the tab bar is back")
        XCTAssertFalse(app.descendants(matching: .any)["book-page"].exists, "the book closed")
    }

    /// F7: a Project Gutenberg pack's own pages, in Night: a book's EPUB link opens the book in Granger's reader.
    func testGutenbergPackOwnPagesOpenTheBook() throws {
        let pack = try env("GRANGER_TEST_GUTENBERG")
        let app = launch(["-debugPack", pack, "-appearance", "night"], online: false)
        app.tabBars.buttons["Library"].tap()
        let stack = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'stack-' AND label CONTAINS 'Germanic'")).firstMatch
        for _ in 0..<8 where !stack.waitForExistence(timeout: 3) { app.swipeUp() }
        XCTAssertTrue(stack.exists, "the pack's collection")
        stack.tap()
        let more = app.buttons["collection-more"]
        XCTAssertTrue(more.waitForExistence(timeout: 15))
        more.tap()
        let own = app.buttons["Open the pack's own pages"]
        XCTAssertTrue(own.waitForExistence(timeout: 5))
        own.tap()
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.waitForExistence(timeout: 20), "the pack's own pages")
        // The pack's list is drawn by its script: a book is a card whose title is words, not a link's label.
        let book = web.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "Mr. Honey's Large Business Dictionary")).firstMatch
        XCTAssertTrue(app.reveal(book, swipes: 6, timeout: 15), "a book in the pack's list")
        book.tap()
        // The pack's script opens the book's page in place, and the same tap hides the bars (Neal's "full screen with
        // no way back", F11): the Back button stays.
        sleep(3)
        shot(app, "f7-book-page")
        if !app.navigationBars.firstMatch.exists { XCTAssertTrue(app.buttons["chrome-back"].exists, "bars hidden: a Back button") }
        // The format buttons are icon-font glyphs with no words, below the book's details: EPUB comes first, then HTML.
        for _ in 0..<3 { web.swipeUp() }
        sleep(2)
        shot(app, "f7-cover")
        let links = app.links.allElementsBoundByIndex
        let wordless = links.filter { l in l.frame.width > 0 && !l.label.unicodeScalars.contains { CharacterSet.letters.contains($0) && $0.value < 0xE000 } }
        guard let epub = wordless.first else { return XCTFail("the book's EPUB link: \(links.map(\.label))") }
        epub.tap()
        XCTAssertTrue(app.descendants(matching: .any)["book-page"].waitForExistence(timeout: 30), "the book in Granger's reader")
        shot(app, "f7-book")
    }
}
