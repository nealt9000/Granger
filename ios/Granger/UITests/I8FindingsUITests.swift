import XCTest

/// Plan I8 Task 1, Neal's Simulator findings, round 1: each fix walked as Neal found it.
final class I8FindingsUITests: XCTestCase {
    /// Plan LB3 round 3: the next run (the unit tests' host is this app) doesn't inherit this class's data.
    override class func tearDown() { CleanData.leaveClean(); super.tearDown() }
    override func setUp() { continueAfterFailure = false; CleanData.renew() }

    private func env(_ key: String) throws -> String {
        guard let v = ProcessInfo.processInfo.environment[key], !v.isEmpty else { throw XCTSkip("no \(key): run through tools/ios/test.sh") }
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
        // The subject's rooms come from Wikipedia's index after the page opens; late in a full run that took longer than
        // the 30 s the reveal waited, and its swipes then ran past them (the round 3 full run). Wait for them first.
        _ = room.waitForExistence(timeout: 120)
        XCTAssertTrue(app.reveal(room, timeout: 5), "the subject's rooms")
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

    /// Whether the reader's bars are up: the tab bar can be tapped.
    private func barsShown(_ app: XCUIApplication, tab: String = "Home") -> Bool {
        let button = app.tabBars.buttons[tab]
        return button.exists && button.isHittable
    }

    /// F11, as G1 changed it: bars hidden by a tap in the page leave nothing over the words; the next tap brings the
    /// bars back with their Back, which closes the reader, and the tab bar is there again.
    func testHiddenBarsKeepAWayOut() {
        let app = launch(["-debugOpen", "en:Moon", "-debugReader", "YES"])
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.waitForExistence(timeout: 30), "the reader")
        // The web view is there before the article is: a tap before the page and its tap script have loaded does
        // nothing (the round 3 full run tapped at 11 s, with Wikimedia slow). Wait for the article's words.
        XCTAssertTrue(web.staticTexts.element(boundBy: 8).waitForExistence(timeout: 90), "the article loaded")
        sleep(2)
        XCTAssertTrue(barsShown(app), "the bars at first")
        // A tap on plain words in the middle of the page hides the bars (a link or a picture doesn't).
        var spot: CGFloat = 0.55
        for y in [0.55, 0.62, 0.7, 0.48, 0.78, 0.4, 0.55, 0.62, 0.7, 0.48] where barsShown(app) {
            spot = y
            web.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: y)).tap()
            sleep(1)
        }
        XCTAssertFalse(barsShown(app), "bars hidden")
        XCTAssertFalse(app.buttons["chrome-back"].exists, "nothing left over the words (G1)")
        shot(app, "g1-hidden")
        web.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: spot)).tap()
        let back = app.navigationBars.buttons.firstMatch
        XCTAssertTrue(back.waitForExistence(timeout: 5) && barsShown(app), "one tap brings the bars and their Back")
        shot(app, "g1-shown")
        back.tap()
        XCTAssertTrue(app.buttons["read-full"].waitForExistence(timeout: 10), "back on the topic page")
        XCTAssertTrue(barsShown(app), "the tab bar is back")
    }

    /// F11 and G1 in the e-book reader: a tap hides the bars with nothing left over the page; the next brings them
    /// back, and their Back closes the book.
    func testBookReaderHiddenBarsKeepAWayOut() throws {
        let epub = try env("GRANGER_TEST_EPUB")
        let app = launch(["-reading.font_scale", "1.0", "-reading.theme", "APP", "-debugBook", epub], online: false)
        XCTAssertTrue(app.descendants(matching: .any)["book-page"].waitForExistence(timeout: 30), "the book")
        sleep(3)
        let middle = app.windows.firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45))
        for _ in 0..<3 where barsShown(app, tab: "Library") {
            middle.tap()
            sleep(2)
        }
        XCTAssertFalse(barsShown(app, tab: "Library"), "bars hidden")
        XCTAssertFalse(app.buttons["chrome-back"].exists, "nothing left over the page (G1)")
        middle.tap()
        let back = app.navigationBars.buttons.firstMatch
        XCTAssertTrue(back.waitForExistence(timeout: 5) && barsShown(app, tab: "Library"), "one tap brings the bars and their Back")
        back.tap()
        XCTAssertTrue(app.tabBars.buttons["Library"].waitForExistence(timeout: 10) && barsShown(app, tab: "Library"), "the tab bar is back")
        XCTAssertFalse(app.descendants(matching: .any)["book-page"].exists, "the book closed")
    }

    /// F7: a Project Gutenberg pack's own pages, in Night: a book's EPUB link opens the book in Granger's reader.
    func testGutenbergPackOwnPagesOpenTheBook() throws {
        let pack = try env("GRANGER_TEST_GUTENBERG")
        let app = launch(["-debugPack", pack, "-appearance", "night"], online: false)
        app.tabBars.buttons["Library"].tap()
        // Plan LB2: the pack's collection is on On this phone: in Your files without a catalog, else on Literature's shelf.
        var stack = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'files-' AND label CONTAINS 'Germanic'")).firstMatch
        let literature = app.buttons["phone-tile-literature"]
        if !stack.waitForExistence(timeout: 10), literature.waitForExistence(timeout: 5) {
            literature.tap()
            stack = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'phone-collection-' AND label CONTAINS 'Germanic'")).firstMatch
        }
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
        // The pack's script opens the book's page in place, and the same tap hid the bars (Neal's "full screen with no
        // way back", F11): the new page brings them back with their Back (G1).
        sleep(3)
        shot(app, "f7-book-page")
        XCTAssertTrue(barsShown(app, tab: "Library"), "the book's page comes with the bars")
        XCTAssertFalse(app.buttons["chrome-back"].exists)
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

    // MARK: - Round 2 (2026-11-30)

    /// G2: Project Gutenberg's list in Get more opens a pack on the phone as its Library collection, as Android's; the
    /// pack's own pages are in the collection's … menu.
    func testGutenbergListOpensTheCollection() throws {
        let pack = try env("GRANGER_TEST_GUTENBERG")
        let app = launch(["-debugPack", pack, "-debugSource", "GUTENBERG"])
        let open = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'open-'")).firstMatch
        XCTAssertTrue(app.reveal(open, swipes: 30, timeout: 60), "the pack on the phone, with Open")
        shot(app, "g2-list")
        open.tap()
        let more = app.buttons["collection-more"]
        XCTAssertTrue(more.waitForExistence(timeout: 15), "its collection")
        XCTAssertFalse(app.webViews.firstMatch.exists, "not the pack's own pages")
        shot(app, "g2-collection")
        more.tap()
        XCTAssertTrue(app.buttons["Open the pack's own pages"].waitForExistence(timeout: 5), "the pack's own pages in the … menu")
    }

    /// G4: search by meaning with the embedder in (the test model and a vector file made at launch). Taps are answered
    /// while Best matches are found, and they come; the times are printed.
    func testMeaningSearchKeepsTheAppAnswering() throws {
        let zim = try env("GRANGER_TEST_ZIM")
        let model = try env("GRANGER_TEST_EMBEDDER")
        let app = launch(["-debugPack", zim, "-debugEmbedder", model, "-debugVectorWords", "soup|bread|chicken"], online: false)
        let notice = app.staticTexts["debug-import-notice"]
        XCTAssertTrue(notice.waitForExistence(timeout: 240), "the vector file made")
        XCTAssertTrue(notice.label.hasPrefix("vectors: ") && notice.label != "vectors: 0", notice.label)
        app.tabBars.buttons["Search"].tap()
        let field = app.searchFields.firstMatch
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap()
        field.typeText("a warm bowl of broth for a cold winter evening\n")
        let asked = Date()
        // While Best matches are found, the tab bar answers.
        let home = app.tabBars.buttons["Home"]
        home.tap()
        let selected = expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: home)
        wait(for: [selected], timeout: 5)
        let tapMs = Int(Date().timeIntervalSince(asked) * 1000)
        app.tabBars.buttons["Search"].tap()
        let hit = app.buttons.matching(NSPredicate(format: "identifier == 'search-hit' OR identifier == 'search-book-hit'")).firstMatch
        if !hit.waitForExistence(timeout: 5) {
            // The tab came back empty: ask again.
            let again = app.searchFields.firstMatch
            again.tap()
            if let typed = again.value as? String, !typed.isEmpty, typed != "Search" { again.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: typed.count)) }
            again.typeText("a warm bowl of broth for a cold winter evening\n")
        }
        XCTAssertTrue(hit.waitForExistence(timeout: 60), "Best matches come")
        let looking = app.staticTexts["search-best-looking"]
        let gone = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: looking)
        wait(for: [gone], timeout: 60)
        let bestMs = Int(Date().timeIntervalSince(asked) * 1000)
        print("G4 MEANING SEARCH: tab answered in \(tapMs) ms; Best matches final \(bestMs) ms after asking")
        shot(app, "g4-matches")
        // And the app still answers afterwards.
        home.tap()
        wait(for: [expectation(for: NSPredicate(format: "isSelected == true"), evaluatedWith: home)], timeout: 5)
    }

    /// G14: Outfitting's taps do what Android's do. No Get beside a domain; a domain opens its Kiwix packs; a source opens
    /// to its files, here a pack added by hand.
    func testOutfittingTapsOpenWhatAndroidsDo() throws {
        let zim = try env("GRANGER_TEST_ZIM")
        let app = launch(["-debugPack", zim])
        app.tabBars.buttons["Library"].tap()
        let more = app.buttons["More"]
        XCTAssertTrue(more.waitForExistence(timeout: 30), "Library's menu")
        more.tap()
        app.buttons["Outfitting"].tap()
        let domain = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'outfitting-domain-'")).firstMatch
        XCTAssertTrue(app.reveal(domain, timeout: 30), "the domains")
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Get '")).firstMatch.exists, "no Get beside a domain")
        shot(app, "outfitting-domains")
        domain.tap()
        XCTAssertFalse(app.navigationBars["Outfitting"].waitForExistence(timeout: 3), "the domain's packs opened")
        shot(app, "outfitting-domain-packs")
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let kiwix = app.buttons["outfitting-source-KIWIX"]
        XCTAssertTrue(app.reveal(kiwix, timeout: 30), "Kiwix under By source")
        kiwix.tap()
        XCTAssertTrue(app.reveal(app.staticTexts["Added by hand; can't be verified"], timeout: 10), "the source's files")
        shot(app, "outfitting-source-files")
    }

    // MARK: - Round 4 (2026-12-02)

    /// G15: the reader's Aa has "Wikipedia's own look", off by default, beside the text size. Turned on, the page shows
    /// again (in Wikipedia's colours) and the setting stays on.
    func testAaOffersWikipediasOwnLook() {
        let app = launch(["-debugOpen", "en:Moon", "-debugReader", "YES"])
        let web = app.webViews.firstMatch
        XCTAssertTrue(web.waitForExistence(timeout: 30), "the reader")
        XCTAssertTrue(web.staticTexts.element(boundBy: 8).waitForExistence(timeout: 90), "the article loaded")
        app.buttons["Text settings"].tap()
        let look = app.switches["wiki-own-look"]
        XCTAssertTrue(look.waitForExistence(timeout: 10), "Wikipedia's own look in Aa")
        XCTAssertTrue(app.staticTexts["Wikipedia's own look"].exists)
        XCTAssertEqual(look.value as? String, "0", "off by default")
        shot(app, "g15-aa")
        look.coordinate(withNormalizedOffset: CGVector(dx: 0.95, dy: 0.5)).tap()
        XCTAssertEqual(look.value as? String, "1", "on")
        app.swipeDown(velocity: .fast)
        XCTAssertTrue(web.staticTexts.element(boundBy: 8).waitForExistence(timeout: 90), "the article shown again")
        shot(app, "g15-own-look")
        app.buttons["Text settings"].tap()
        XCTAssertTrue(look.waitForExistence(timeout: 10))
        XCTAssertEqual(look.value as? String, "1", "still on")
    }
}
